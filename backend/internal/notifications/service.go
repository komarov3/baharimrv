// Package notifications — multi-channel user notifications for BahariMRV.
//
// Notifies users about key lifecycle events:
//   - Planting record anchored on IOTA Testnet
//   - Verification decision (approved/rejected)
//   - Restoration claim received from Jahazi
//   - Restoration claim matched to planting activity
//   - Certificate issued to a tourist (via Jahazi callback)
//
// Channels: SMS (Twilio), Email (Resend), and in-app notifications stored in DB.
// Mock mode when credentials are not set — messages are logged instead of sent.
//
// Pattern from EcoTrack's NotificationService (Firebase FCM + DB persistence).
// BahariMRV uses SMS/Email instead of FCM because the primary client is the
// Android app (which receives push via a separate channel) and the web admin
// dashboard (which polls the DB).
package notifications

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/url"
	"os"
	"strings"
	"time"

	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
	"gorm.io/gorm"
)

// Service sends notifications through available channels and persists them in DB.
type Service struct {
	db           *gorm.DB
	httpClient   *http.Client
	logger       *slog.Logger
	smsBaseURL   string
	emailBaseURL string
}

// NewService creates a notification service. When provider credentials are
// not set, messages are logged with [DEV] prefix — the flow is fully testable
// without external services.
func NewService(db *gorm.DB) *Service {
	return &Service{
		db:           db,
		httpClient:   &http.Client{Timeout: 15 * time.Second},
		logger:       slog.Default().With("component", "notifications"),
		smsBaseURL:   "https://api.twilio.com",
		emailBaseURL: "https://api.resend.com",
	}
}

// Notification is the persisted row for one sent notification. It is defined in
// internal/models (and registered in models.All) so the migration-vs-schema
// guard in internal/database fails when its columns drift.
type Notification = models.Notification

// Notify persists an in-app notification for a user and fires the best-effort
// SMS/email channels. The persisted row is the source of truth: if it cannot be
// written the call reports the failure rather than logging a sent notification
// that no client will ever list.
func (s *Service) Notify(ctx context.Context, userID, title, body, notifType string, data map[string]string) error {
	if s.db == nil {
		return errors.New("notifications: no database")
	}
	var user models.User
	if err := s.db.Where("id = ?", userID).First(&user).Error; err != nil {
		s.logger.Error("notification recipient not found", "userId", userID, "type", notifType, "error", err)
		return fmt.Errorf("notification recipient %s: %w", userID, err)
	}
	dataJSON, _ := json.Marshal(data)
	notif := Notification{
		ID:        uuid.NewString(),
		UserID:    userID,
		Title:     title,
		Body:      body,
		Type:      notifType,
		Data:      string(dataJSON),
		IsRead:    false,
		CreatedAt: time.Now().UTC(),
	}
	if err := s.db.Create(&notif).Error; err != nil {
		s.logger.Error("failed to persist notification", "userId", userID, "type", notifType, "error", err)
		return fmt.Errorf("persist notification: %w", err)
	}

	// SMS (Twilio) and email (Resend) are best-effort side effects of the same
	// event; an unread in-app row survives either one failing.
	// External sends outlive the caller's request, so detach cancellation (nil-safe:
	// some tests pass a nil context); httpClient.Timeout still bounds each call.
	if ctx == nil {
		ctx = context.Background()
	}
	ctx = context.WithoutCancel(ctx)
	if user.Phone != "" {
		go func(to string) {
			if err := s.sendSMS(ctx, to, body); err != nil {
				s.logger.Error("external SMS not accepted by provider", "userId", userID, "error", err)
			}
		}(user.Phone)
	}
	if user.Email != "" {
		go func(to string) {
			if err := s.sendEmail(ctx, to, title, body); err != nil {
				s.logger.Error("external email not accepted by provider", "userId", userID, "error", err)
			}
		}(user.Email)
	}

	s.logger.Info("in-app notification persisted", "userId", userID, "type", notifType, "id", notif.ID)
	return nil
}

// ── Conservation-specific notification helpers ──────────────────────────────

// NotifyPlantingAnchored notifies the PM and field monitor that a planting
// record has been anchored on IOTA Testnet.
func (s *Service) NotifyPlantingAnchored(ctx context.Context, pmID, monitorID, projectName, species string, seedlings int, txHash string) {
	title := "🌱 Planting Record Anchored on IOTA"
	body := fmt.Sprintf("Your planting of %d %s seedlings at %s has been anchored on IOTA Testnet. TX: %s",
		seedlings, species, projectName, truncateHash(txHash))

	data := map[string]string{
		"type":        "planting_anchored",
		"species":     species,
		"seedlings":   fmt.Sprintf("%d", seedlings),
		"txHash":      txHash,
		"projectName": projectName,
	}

	s.Notify(ctx, pmID, title, body, "planting_anchored", data)
	if monitorID != "" && monitorID != pmID {
		s.Notify(ctx, monitorID, title, body, "planting_anchored", data)
	}
}

// NotifyVerificationDecision notifies the PM about a verifier's decision.
func (s *Service) NotifyVerificationDecision(ctx context.Context, pmID, activityID, projectName, decision, statement string) {
	var title, body string
	if decision == models.DecisionApprove {
		title = "✅ Verification Approved"
		body = fmt.Sprintf("Your conservation activity at %s has been verified. Statement: %s", projectName, truncate(statement, 100))
	} else {
		title = "❌ Verification Rejected"
		body = fmt.Sprintf("Your conservation activity at %s was rejected. Reason: %s", projectName, truncate(statement, 100))
	}

	data := map[string]string{
		"type":        "verification_decision",
		"activityId":  activityID,
		"decision":    decision,
		"projectName": projectName,
	}

	s.Notify(ctx, pmID, title, body, "verification_decision", data)
}

// NotifyRestorationClaimReceived notifies the PM that Jahazi sent a restoration claim.
func (s *Service) NotifyRestorationClaimReceived(ctx context.Context, pmID, projectName, species string, units int, contributorCount int) {
	title := "⚡ Restoration Claim Received from Jahazi"
	body := fmt.Sprintf("Jahazi has claimed restoration for %d %s seedlings at %s from %d tourist contributors. The next planting activity will be matched to this claim.",
		units, species, projectName, contributorCount)

	data := map[string]string{
		"type":             "restoration_claim",
		"species":          species,
		"units":            fmt.Sprintf("%d", units),
		"contributorCount": fmt.Sprintf("%d", contributorCount),
		"projectName":      projectName,
	}

	s.Notify(ctx, pmID, title, body, "restoration_claim", data)
}

// NotifyRestorationMatched notifies the PM that a planting activity matched a restoration claim.
func (s *Service) NotifyRestorationMatched(ctx context.Context, pmID, projectName, species string, planted, claimed int) {
	title := "🔗 Restoration Claim Matched"
	body := fmt.Sprintf("Your planting of %d %s seedlings at %s matched a Jahazi restoration claim for %d seedlings. Tourist certificates will be issued.",
		planted, species, projectName, claimed)

	data := map[string]string{
		"type":        "restoration_matched",
		"species":     species,
		"planted":     fmt.Sprintf("%d", planted),
		"claimed":     fmt.Sprintf("%d", claimed),
		"projectName": projectName,
	}

	s.Notify(ctx, pmID, title, body, "restoration_matched", data)
}

// NotifyCertificateIssued notifies a tourist (via Jahazi callback) that their certificate is ready.
// This is stored in DB for the web portal; the actual push notification to the tourist is sent by Jahazi.
func (s *Service) NotifyCertificateIssued(ctx context.Context, pmID, certCode, touristName string, seedlings int, co2eKg float64) {
	title := "🏆 Conservation Certificate Issued"
	body := fmt.Sprintf("A certificate (%s) has been issued to %s for %d seedlings and %.1f kg CO₂e (5-yr estimate).",
		certCode, touristName, seedlings, co2eKg)

	data := map[string]string{
		"type":        "certificate_issued",
		"certCode":    certCode,
		"touristName": touristName,
		"seedlings":   fmt.Sprintf("%d", seedlings),
		"co2eKg":      fmt.Sprintf("%.1f", co2eKg),
	}

	s.Notify(ctx, pmID, title, body, "certificate_issued", data)
}

// ── Channel implementations ──────────────────────────────────────────────────

// sendSMS posts to Twilio's Messages endpoint when all three Twilio variables are set.
// A nil return with credentials set means Twilio accepted the message into its queue
// (HTTP 2xx) — never that a handset received it. Without complete credentials it logs
// a [DEV] line and sends nothing.
func (s *Service) sendSMS(ctx context.Context, to, message string) error {
	sid := os.Getenv("TWILIO_ACCOUNT_SID")
	token := os.Getenv("TWILIO_AUTH_TOKEN")
	from := os.Getenv("TWILIO_FROM_NUMBER")

	if sid == "" || token == "" || from == "" {
		s.logger.Debug("[DEV] SMS notification (not sent externally; Twilio credentials incomplete)", "to", to, "body", message)
		return nil
	}

	form := url.Values{"To": {to}, "From": {from}, "Body": {message}}
	endpoint := strings.TrimRight(s.smsBaseURL, "/") + "/2010-04-01/Accounts/" + url.PathEscape(sid) + "/Messages.json"
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, strings.NewReader(form.Encode()))
	if err != nil {
		return fmt.Errorf("build Twilio request: %w", err)
	}
	req.SetBasicAuth(sid, token)
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")

	resp, err := s.httpClient.Do(req)
	if err != nil {
		return fmt.Errorf("Twilio send: %w", err)
	}
	defer resp.Body.Close()
	snippet, _ := io.ReadAll(io.LimitReader(resp.Body, 4096))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return fmt.Errorf("Twilio returned %s: %s", resp.Status, strings.TrimSpace(string(snippet)))
	}
	s.logger.Info("SMS accepted by Twilio", "to", to, "status", resp.StatusCode)
	return nil
}

// defaultEmailFrom is Resend's documented shared sender for unverified domains;
// set RESEND_FROM to a sender on a verified domain for production delivery.
const defaultEmailFrom = "BahariMRV <onboarding@resend.dev>"

// sendEmail posts to Resend's /emails API when RESEND_API_KEY is set. A nil return
// means Resend accepted the message (HTTP 2xx), not that it reached an inbox.
func (s *Service) sendEmail(ctx context.Context, to, subject, body string) error {
	key := os.Getenv("RESEND_API_KEY")
	if key == "" {
		s.logger.Debug("[DEV] Email notification (not sent externally; RESEND_API_KEY unset)", "to", to, "subject", subject)
		return nil
	}
	from := os.Getenv("RESEND_FROM")
	if from == "" {
		from = defaultEmailFrom
	}
	payload, err := json.Marshal(map[string]any{
		"from": from, "to": []string{to}, "subject": subject, "text": body,
	})
	if err != nil {
		return fmt.Errorf("encode Resend payload: %w", err)
	}
	endpoint := strings.TrimRight(s.emailBaseURL, "/") + "/emails"
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, strings.NewReader(string(payload)))
	if err != nil {
		return fmt.Errorf("build Resend request: %w", err)
	}
	req.Header.Set("Authorization", "Bearer "+key)
	req.Header.Set("Content-Type", "application/json")

	resp, err := s.httpClient.Do(req)
	if err != nil {
		return fmt.Errorf("Resend send: %w", err)
	}
	defer resp.Body.Close()
	snippet, _ := io.ReadAll(io.LimitReader(resp.Body, 4096))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return fmt.Errorf("Resend returned %s: %s", resp.Status, strings.TrimSpace(string(snippet)))
	}
	s.logger.Info("Email accepted by Resend", "to", to, "status", resp.StatusCode)
	return nil
}

// ── Reading the feed ─────────────────────────────────────────────────────────

// ErrNotificationNotFound is returned when a mark-read call names a row that is
// not an unread notification belonging to the caller.
var ErrNotificationNotFound = errors.New("notification not found")

// ListForUser returns the newest notifications for one user, unread first is not
// implied: the client renders the feed in arrival order and badges the unread.
func (s *Service) ListForUser(userID string, limit int) ([]Notification, error) {
	if limit <= 0 || limit > 100 {
		limit = 20
	}
	var notifs []Notification
	if err := s.db.Where("user_id = ?", userID).Order("created_at desc").Limit(limit).Find(&notifs).Error; err != nil {
		return nil, err
	}
	return notifs, nil
}

func (s *Service) UnreadCount(userID string) (int64, error) {
	var count int64
	if err := s.db.Model(&Notification{}).Where("user_id = ? AND is_read = ?", userID, false).Count(&count).Error; err != nil {
		return 0, err
	}
	return count, nil
}

// MarkRead scopes the update to the caller: a notification id is not an
// authorisation to change somebody else's feed.
func (s *Service) MarkRead(userID, notifID string) error {
	result := s.db.Model(&Notification{}).
		Where("id = ? AND user_id = ? AND is_read = ?", notifID, userID, false).
		Update("is_read", true)
	if result.Error != nil {
		return result.Error
	}
	if result.RowsAffected == 0 {
		return ErrNotificationNotFound
	}
	return nil
}

func (s *Service) MarkAllRead(userID string) (int64, error) {
	result := s.db.Model(&Notification{}).
		Where("user_id = ? AND is_read = ?", userID, false).
		Update("is_read", true)
	return result.RowsAffected, result.Error
}

// ── Helpers ──────────────────────────────────────────────────────────────────

func truncate(s string, max int) string {
	if len(s) <= max {
		return s
	}
	return s[:max] + "…"
}

func truncateHash(h string) string {
	if h == "" {
		return "pending"
	}
	if len(h) > 20 {
		return h[:8] + "…" + h[len(h)-8:]
	}
	return h
}
