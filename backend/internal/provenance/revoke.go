package provenance

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"strings"
	"time"

	"github.com/baharilink/baharimrv/internal/chain"
	"github.com/baharilink/baharimrv/internal/domain"
	"github.com/baharilink/baharimrv/internal/models"
	"gorm.io/gorm"
)

// Notifier is the in-app feed. verification uses the same one-method shape so a
// service never has to know how a notification is delivered.
type Notifier interface {
	Notify(ctx context.Context, userID, title, body, kind string, data map[string]string) error
}

func (s *Service) SetNotifier(n Notifier) { s.notifier = n }

var (
	ErrAlreadyRevoked = errors.New("this achievement is already revoked")
	ErrNotRevocable   = errors.New("this achievement has no on-chain anchor to revoke")
)

// The three states a revoked row can be in. "unpublished" is deliberately visible:
// emit_revoked needs the AdminCap, and an environment without custody of it can
// still retract a claim for its own users, but it must not imply the ledger knows.
const (
	RevocationNone        = "none"
	RevocationPublished   = "published"
	RevocationUnpublished = "unpublished"
)

// RevocationState names what the ledger has been told about one event.
func RevocationState(event models.ProvenanceEvent) string {
	if event.RevokedAt == nil {
		return RevocationNone
	}
	if event.RevokeTxRef != "" {
		return RevocationPublished
	}
	return RevocationUnpublished
}

// RevokeRecord is what the public verification report needs: whether the platform
// recorded an AnchorRevoked event for an anchor object, and whether the ledger was
// told. The frozen chain object cannot answer either question.
type RevokeRecord struct {
	RevokedAt time.Time
	Reason    string
	Published bool
	TxRef     string
}

// RevocationForObject looks the anchor object up by its on-chain id. The second
// result is false when nothing was ever revoked, which is different from a
// revocation that has not been published yet.
func (s *Service) RevocationForObject(objectID string) (RevokeRecord, bool) {
	if objectID == "" {
		return RevokeRecord{}, false
	}
	var event models.ProvenanceEvent
	err := s.db.Select("revoked_at", "revoke_reason", "revoke_tx_ref").
		Where("object_id = ? AND revoked_at IS NOT NULL", objectID).
		Order("revoked_at desc").First(&event).Error
	if err != nil || event.RevokedAt == nil {
		return RevokeRecord{}, false
	}
	return RevokeRecord{
		RevokedAt: event.RevokedAt.UTC(), Reason: event.RevokeReason,
		Published: event.RevokeTxRef != "", TxRef: event.RevokeTxRef,
	}, true
}

// Revoke records an AnchorRevoked decision and, when the adapter can pay for the
// transaction, publishes it. The on-chain anchor is frozen, so publication is an
// event rather than a mutation, and a failure to publish leaves the retraction in
// revoke_error instead of pretending the ledger was told.
func (s *Service) Revoke(ctx context.Context, eventID, actorID, reason string) (models.ProvenanceEvent, error) {
	reason = strings.TrimSpace(reason)
	if reason == "" {
		return models.ProvenanceEvent{}, domain.Invalid("a written revocation reason is required")
	}
	var event models.ProvenanceEvent
	if err := s.db.First(&event, "id = ?", eventID).Error; err != nil {
		if errors.Is(err, gorm.ErrRecordNotFound) {
			return models.ProvenanceEvent{}, ErrNotFound
		}
		return models.ProvenanceEvent{}, err
	}
	if event.RevokedAt != nil || event.Status == StatusRevoked {
		return event, ErrAlreadyRevoked
	}
	// A pending or failed event was never anchored, so there is nothing on chain to
	// retract; superseded and disputed events can still be revoked, because the
	// anchor object stays readable and citable even after a later version exists.
	switch event.Status {
	case StatusAnchored, StatusSuperseded, StatusDisputed:
	default:
		return event, ErrNotRevocable
	}

	now := s.now().UTC()
	updates := map[string]any{
		"status": StatusRevoked, "revoked_at": now, "revoked_by": actorID, "revoke_reason": reason,
	}
	switch revoker, ok := s.chain.(chain.Revoker); {
	case !ok:
		updates["revoke_error"] = "the configured chain adapter cannot publish a revocation"
	case event.ObjectID == "":
		updates["revoke_error"] = "the event has no anchor object id to revoke"
	default:
		result, err := revoker.RevokeAnchor(ctx, chain.RevokeRequest{
			EventID: event.ID, ObjectID: event.ObjectID, Reason: reason,
		})
		if err != nil {
			updates["revoke_error"] = safeError(err)
		} else {
			updates["revoke_tx_ref"] = result.TransactionRef
		}
	}

	// The condition closes the window between the read above and this write, so two
	// admins revoking at once cannot both append a notification.
	result := s.db.Model(&models.ProvenanceEvent{}).
		Where("id = ? AND revoked_at IS NULL", event.ID).Updates(updates)
	if result.Error != nil {
		return event, result.Error
	}
	if result.RowsAffected == 0 {
		return event, ErrAlreadyRevoked
	}
	if err := s.db.First(&event, "id = ?", event.ID).Error; err != nil {
		return event, err
	}
	s.notifyRevocation(ctx, event)
	return event, nil
}

func (s *Service) notifyRevocation(ctx context.Context, event models.ProvenanceEvent) {
	if s.notifier == nil {
		return
	}
	var activity models.ConservationActivity
	if err := s.db.Select("manager_id", "title").First(&activity, "id = ?", event.ActivityID).Error; err != nil {
		return
	}
	published := "This has not been published to the ledger yet"
	if event.RevokeTxRef != "" {
		published = "The revocation is recorded on " + s.chain.Network()
	}
	_ = s.notifier.Notify(ctx, activity.ManagerID, "Anchored claim revoked",
		fmt.Sprintf("%s was revoked. %s.", activity.Title, published), "anchor_revoked", map[string]string{
			"activityId": event.ActivityID, "eventId": event.ID,
			"revocationState": RevocationState(event),
		})
}

// ReconcileRevocations brings the ledger and the local record back in line, in both
// directions: a revocation that was decided but never published is retried, and an
// AnchorRevoked event that was emitted by someone outside the platform is picked up
// so the proof report stops presenting the claim as intact.
//
// Adapters without revocation support have nothing to reconcile, and this returns 0.
func (s *Service) ReconcileRevocations(ctx context.Context) (int, error) {
	revoker, ok := s.chain.(chain.Revoker)
	if !ok {
		return 0, nil
	}
	var pending []models.ProvenanceEvent
	if err := s.db.Where("revoked_at IS NOT NULL AND revoke_tx_ref = '' AND object_id <> ''").
		Order("revoked_at asc").Limit(20).Find(&pending).Error; err != nil {
		return 0, err
	}
	handled := 0
	for _, event := range pending {
		result, err := revoker.RevokeAnchor(ctx, chain.RevokeRequest{
			EventID: event.ID, ObjectID: event.ObjectID, Reason: event.RevokeReason,
		})
		if err != nil {
			if err := s.db.Model(&models.ProvenanceEvent{}).Where("id = ?", event.ID).
				Update("revoke_error", safeError(err)).Error; err != nil {
				return handled, err
			}
			continue
		}
		if err := s.db.Model(&models.ProvenanceEvent{}).Where("id = ?", event.ID).
			Updates(map[string]any{"revoke_tx_ref": result.TransactionRef, "revoke_error": ""}).Error; err != nil {
			return handled, err
		}
		handled++
	}
	if err := s.discoverRevocations(ctx, revoker); err != nil {
		slog.Warn("revocation event scan failed", "error", err)
	}
	return handled, nil
}

// discoverRevocations asks the ledger about anchored events whose revocation state
// was never recorded locally. Anchored rows are scanned oldest-first and bounded, so
// a large history cannot turn the loop into an unbounded RPC fan-out.
func (s *Service) discoverRevocations(ctx context.Context, revoker chain.Revoker) error {
	var candidates []models.ProvenanceEvent
	if err := s.db.Select("id", "object_id").
		Where("status IN ? AND object_id <> '' AND revoked_at IS NULL",
			[]string{StatusAnchored, StatusSuperseded, StatusDisputed}).
		Order("created_at asc").Limit(50).Find(&candidates).Error; err != nil {
		return err
	}
	now := s.now().UTC()
	for _, candidate := range candidates {
		found, err := revoker.ReadRevocation(ctx, candidate.ObjectID)
		if err != nil {
			// An unavailable event read is not evidence that nothing was revoked.
			continue
		}
		if !found.Published {
			continue
		}
		if err := s.db.Model(&models.ProvenanceEvent{}).
			Where("id = ? AND revoked_at IS NULL", candidate.ID).
			Updates(map[string]any{
				"status": StatusRevoked, "revoked_at": now,
				"revoke_reason": "revoked on-chain by an authorised issuer",
				"revoke_tx_ref": found.TransactionRef,
				"revoke_error":  "",
			}).Error; err != nil {
			return err
		}
	}
	return nil
}

// RevocationRunLoop keeps the local revocation record in step with the ledger. It is
// a no-op for adapters that cannot emit or read revocation events, so a sandbox
// deployment never spends requests on it.
func (s *Service) RevocationRunLoop(ctx context.Context, interval time.Duration) {
	if _, ok := s.chain.(chain.Revoker); !ok {
		return
	}
	if interval <= 0 {
		interval = 15 * time.Minute
	}
	ticker := time.NewTicker(interval)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			if _, err := s.ReconcileRevocations(ctx); err != nil {
				slog.Warn("revocation reconciliation failed", "error", err)
			}
		}
	}
}
