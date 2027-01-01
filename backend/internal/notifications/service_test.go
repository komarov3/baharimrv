package notifications

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/database"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
	"gorm.io/gorm"
)

// openMigratedDB runs the real embedded migrations, not AutoMigrate: the feed was
// broken precisely because no migration ever created the table the service writes.
func openMigratedDB(t *testing.T) *gorm.DB {
	t.Helper()
	dsn := "file:" + filepath.Join(t.TempDir(), "notifications.db") + "?_busy_timeout=5000"
	db, err := database.Open(dsn, false)
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	return db
}

func seedUser(t *testing.T, db *gorm.DB, email string) models.User {
	t.Helper()
	user := models.User{
		ID: uuid.NewString(), Email: email, PasswordHash: "x", DisplayName: "Field Monitor",
		Role: "field_monitor", Status: "active", CreatedAt: time.Now().UTC(), UpdatedAt: time.Now().UTC(),
	}
	if err := db.Create(&user).Error; err != nil {
		t.Fatalf("create user: %v", err)
	}
	return user
}

func TestNotifyPersistsAndListsNewestFirst(t *testing.T) {
	db := openMigratedDB(t)
	svc := NewService(db)
	user := seedUser(t, db, "monitor@example.co.ke")

	if err := svc.Notify(context.Background(), user.ID, "Anchor landed", "Record anchored on testnet", "planting_anchored", map[string]string{"txHash": "0xabc"}); err != nil {
		t.Fatalf("notify: %v", err)
	}
	time.Sleep(2 * time.Millisecond)
	if err := svc.Notify(context.Background(), user.ID, "Verification approved", "Your record was approved", "verification_decision", nil); err != nil {
		t.Fatalf("notify second: %v", err)
	}

	items, err := svc.ListForUser(user.ID, 20)
	if err != nil {
		t.Fatalf("list: %v", err)
	}
	if len(items) != 2 {
		t.Fatalf("expected 2 notifications, got %d", len(items))
	}
	if items[0].Type != "verification_decision" {
		t.Fatalf("expected newest first, got %q then %q", items[0].Type, items[1].Type)
	}
	if items[1].Data == "" || items[1].Title != "Anchor landed" || items[1].IsRead {
		t.Fatalf("unexpected first row: %+v", items[1])
	}

	unread, err := svc.UnreadCount(user.ID)
	if err != nil {
		t.Fatalf("unread: %v", err)
	}
	if unread != 2 {
		t.Fatalf("expected 2 unread, got %d", unread)
	}
}

func TestMarkReadIsScopedToTheOwner(t *testing.T) {
	db := openMigratedDB(t)
	svc := NewService(db)
	owner := seedUser(t, db, "owner@example.co.ke")
	other := seedUser(t, db, "other@example.co.ke")

	if err := svc.Notify(context.Background(), owner.ID, "t", "b", "certificate_issued", nil); err != nil {
		t.Fatalf("notify: %v", err)
	}
	var stored Notification
	if err := db.Where("user_id = ?", owner.ID).First(&stored).Error; err != nil {
		t.Fatalf("read back: %v", err)
	}

	if err := svc.MarkRead(other.ID, stored.ID); !errors.Is(err, ErrNotificationNotFound) {
		t.Fatalf("expected ErrNotificationNotFound for a non-owner, got %v", err)
	}
	if unread, _ := svc.UnreadCount(owner.ID); unread != 1 {
		t.Fatalf("another user's mark-read changed the owner's feed: unread=%d", unread)
	}

	if err := svc.MarkRead(owner.ID, stored.ID); err != nil {
		t.Fatalf("owner mark-read: %v", err)
	}
	if err := svc.MarkRead(owner.ID, stored.ID); !errors.Is(err, ErrNotificationNotFound) {
		t.Fatalf("expected re-marking a read row to report not found, got %v", err)
	}
	if unread, _ := svc.UnreadCount(owner.ID); unread != 0 {
		t.Fatalf("expected 0 unread, got %d", unread)
	}
}

func TestMarkAllReadOnlyTouchesTheCaller(t *testing.T) {
	db := openMigratedDB(t)
	svc := NewService(db)
	owner := seedUser(t, db, "bulk@example.co.ke")
	other := seedUser(t, db, "bystander@example.co.ke")
	for i := 0; i < 3; i++ {
		if err := svc.Notify(context.Background(), owner.ID, "t", "b", "planting_anchored", nil); err != nil {
			t.Fatalf("notify: %v", err)
		}
	}
	if err := svc.Notify(context.Background(), other.ID, "t", "b", "planting_anchored", nil); err != nil {
		t.Fatalf("notify other: %v", err)
	}

	updated, err := svc.MarkAllRead(owner.ID)
	if err != nil {
		t.Fatalf("mark all: %v", err)
	}
	if updated != 3 {
		t.Fatalf("expected 3 rows updated, got %d", updated)
	}
	if unread, _ := svc.UnreadCount(other.ID); unread != 1 {
		t.Fatalf("mark-all leaked into another user's feed: unread=%d", unread)
	}
}

func TestNotifyForUnknownRecipientFailsLoudly(t *testing.T) {
	db := openMigratedDB(t)
	svc := NewService(db)
	if err := svc.Notify(context.Background(), uuid.NewString(), "t", "b", "restoration_claim", nil); err == nil {
		t.Fatal("expected an error when the recipient does not exist")
	}
}

func TestListForUserCapsTheLimit(t *testing.T) {
	db := openMigratedDB(t)
	svc := NewService(db)
	user := seedUser(t, db, "cap@example.co.ke")
	if err := svc.Notify(context.Background(), user.ID, "t", "b", "planting_anchored", nil); err != nil {
		t.Fatalf("notify: %v", err)
	}
	if items, err := svc.ListForUser(user.ID, 0); err != nil || len(items) != 1 {
		t.Fatalf("limit 0 must fall back to the default page, got %d items err=%v", len(items), err)
	}
}

func TestSendEmailUsesResendAPIWithConfiguredSender(t *testing.T) {
	t.Setenv("RESEND_API_KEY", "re_unit_key")
	t.Setenv("RESEND_FROM", "alerts@baharimrv.test")
	var logBuf bytes.Buffer
	svc := NewService(nil)
	svc.logger = slog.New(slog.NewTextHandler(&logBuf, nil))
	var hits int
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hits++
		if r.Method != http.MethodPost || r.URL.Path != "/emails" {
			t.Errorf("unexpected request %s %s", r.Method, r.URL.Path)
		}
		if r.Header.Get("Authorization") != "Bearer re_unit_key" {
			t.Errorf("bad authorization header: %q", r.Header.Get("Authorization"))
		}
		var body map[string]any
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			t.Errorf("decode payload: %v", err)
		}
		if body["from"] != "alerts@baharimrv.test" || body["subject"] != "Subject" || body["text"] != "Body text" {
			t.Errorf("unexpected payload fields: %v", body)
		}
		to, ok := body["to"].([]any)
		if !ok || len(to) != 1 || to[0] != "monitor@example.co.ke" {
			t.Errorf("unexpected to field: %v", body["to"])
		}
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write([]byte(`{"id":"re_123"}`))
	}))
	defer srv.Close()
	svc.emailBaseURL = srv.URL

	if err := svc.sendEmail(context.Background(), "monitor@example.co.ke", "Subject", "Body text"); err != nil {
		t.Fatalf("sendEmail: %v", err)
	}
	if hits != 1 {
		t.Fatalf("expected 1 HTTP call, got %d", hits)
	}
	if !strings.Contains(logBuf.String(), "Email accepted by Resend") {
		t.Fatalf("expected provider acceptance log, got %q", logBuf.String())
	}
}

func TestSendEmailReportsProviderFailureWithoutLoggingSuccess(t *testing.T) {
	t.Setenv("RESEND_API_KEY", "re_unit_key")
	t.Setenv("RESEND_FROM", "")
	var logBuf bytes.Buffer
	svc := NewService(nil)
	svc.logger = slog.New(slog.NewTextHandler(&logBuf, nil))
	var gotFrom bool
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var body map[string]any
		_ = json.NewDecoder(r.Body).Decode(&body)
		gotFrom = body["from"] == defaultEmailFrom
		w.WriteHeader(http.StatusUnprocessableEntity)
		_, _ = w.Write([]byte(`{"message":"domain not verified"}`))
	}))
	defer srv.Close()
	svc.emailBaseURL = srv.URL

	err := svc.sendEmail(context.Background(), "monitor@example.co.ke", "Subject", "Body text")
	if err == nil || !strings.Contains(err.Error(), "422") || !strings.Contains(err.Error(), "domain not verified") {
		t.Fatalf("expected 422 error with provider message, got %v", err)
	}
	if !gotFrom {
		t.Fatalf("expected default sender when RESEND_FROM is unset")
	}
	if strings.Contains(logBuf.String(), "accepted by") {
		t.Fatalf("failure must not log acceptance: %q", logBuf.String())
	}
}

func TestSendSMSUsesTwilioFormEndpointWithBasicAuth(t *testing.T) {
	t.Setenv("TWILIO_ACCOUNT_SID", "ACtest123")
	t.Setenv("TWILIO_AUTH_TOKEN", "twilio-secret")
	t.Setenv("TWILIO_FROM_NUMBER", "+254700000001")
	var logBuf bytes.Buffer
	svc := NewService(nil)
	svc.logger = slog.New(slog.NewTextHandler(&logBuf, nil))
	var hits int
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hits++
		if r.Method != http.MethodPost || r.URL.Path != "/2010-04-01/Accounts/ACtest123/Messages.json" {
			t.Errorf("unexpected request %s %s", r.Method, r.URL.Path)
		}
		user, pass, ok := r.BasicAuth()
		if !ok || user != "ACtest123" || pass != "twilio-secret" {
			t.Errorf("bad basic auth: %v %v", user, ok)
		}
		if ct := r.Header.Get("Content-Type"); ct != "application/x-www-form-urlencoded" {
			t.Errorf("bad content type: %q", ct)
		}
		if err := r.ParseForm(); err != nil {
			t.Errorf("parse form: %v", err)
		}
		if r.Form.Get("To") != "+254711111111" || r.Form.Get("From") != "+254700000001" || r.Form.Get("Body") != "Anchored + plots: 2" {
			t.Errorf("unexpected form values: %v", r.Form)
		}
		w.WriteHeader(http.StatusCreated)
		_, _ = w.Write([]byte(`{"sid":"SM123","status":"queued"}`))
	}))
	defer srv.Close()
	svc.smsBaseURL = srv.URL

	if err := svc.sendSMS(context.Background(), "+254711111111", "Anchored + plots: 2"); err != nil {
		t.Fatalf("sendSMS: %v", err)
	}
	if hits != 1 {
		t.Fatalf("expected 1 HTTP call, got %d", hits)
	}
	if !strings.Contains(logBuf.String(), "SMS accepted by Twilio") {
		t.Fatalf("expected provider acceptance log, got %q", logBuf.String())
	}
}

func TestExternalChannelsSendNothingWithoutCredentials(t *testing.T) {
	for _, k := range []string{"TWILIO_ACCOUNT_SID", "TWILIO_AUTH_TOKEN", "TWILIO_FROM_NUMBER", "RESEND_API_KEY", "RESEND_FROM"} {
		t.Setenv(k, "")
	}
	svc := NewService(nil)
	var logBuf bytes.Buffer
	svc.logger = slog.New(slog.NewTextHandler(&logBuf, &slog.HandlerOptions{Level: slog.LevelDebug}))
	hits := 0
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hits++
		w.WriteHeader(http.StatusOK)
	}))
	defer srv.Close()
	svc.smsBaseURL = srv.URL
	svc.emailBaseURL = srv.URL

	if err := svc.sendSMS(context.Background(), "+254711111111", "body"); err != nil {
		t.Fatalf("sendSMS without credentials should be a dev no-op, got %v", err)
	}
	if err := svc.sendEmail(context.Background(), "a@b.test", "subj", "body"); err != nil {
		t.Fatalf("sendEmail without credentials should be a dev no-op, got %v", err)
	}
	if hits != 0 {
		t.Fatalf("credentials absent yet %d HTTP calls were made", hits)
	}
	if strings.Contains(logBuf.String(), "accepted by") || strings.Count(logBuf.String(), "[DEV]") != 2 {
		t.Fatalf("unexpected channel logs: %q", logBuf.String())
	}
}
