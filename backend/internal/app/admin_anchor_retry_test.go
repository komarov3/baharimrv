package app_test

import (
	"net/http"
	"strings"
	"testing"

	"github.com/baharilink/baharimrv/internal/models"
	"github.com/baharilink/baharimrv/internal/provenance"
)

// The admin anchor queue used to answer "pending" by overwriting the status of an attempt
// that had already happened. Nothing polls anchor_attempts for work, so the row described a
// submission nobody would make, and the record of the failure that motivated the operator
// was gone. Retrying now goes through the provenance service, which submits again and
// appends. These tests hold both halves of that: the old row survives, and a new one appears.

func completionClaim(t *testing.T, f *fixture, w work) (eventID, commitment string) {
	t.Helper()
	history := f.must(http.MethodGet, "/api/v1/activities/"+w.activity+"/provenance",
		w.manager.token, nil, http.StatusOK)
	for _, item := range history.list("events") {
		event, _ := item.(map[string]any)
		if event["type"] == models.ClaimCompletion {
			eventID, _ = event["id"].(string)
			commitment, _ = event["commitment"].(string)
		}
	}
	if eventID == "" || commitment == "" {
		t.Fatalf("no completion commitment was recorded: %s", history.raw)
	}
	return eventID, commitment
}

// anchorRow reads one attempt back out of the admin queue, which is where the console
// decides what to offer.
func anchorRow(t *testing.T, f *fixture, token, attemptID string) map[string]any {
	t.Helper()
	queue := f.must(http.MethodGet, "/api/v1/admin/anchors", token, nil, http.StatusOK)
	for _, item := range queue.list("items") {
		row, _ := item.(map[string]any)
		if row["id"] == attemptID {
			return row
		}
	}
	t.Fatalf("attempt %s is missing from /admin/anchors: %s", attemptID, queue.raw)
	return nil
}

func anchorAttempts(t *testing.T, f *fixture, eventID string) []models.AnchorAttempt {
	t.Helper()
	var attempts []models.AnchorAttempt
	if err := f.app.DB.Where("provenance_event_id = ?", eventID).Order("attempt asc").Find(&attempts).Error; err != nil {
		t.Fatalf("read the attempt rows: %v", err)
	}
	return attempts
}

func TestAdminAnchorRetryAppendsInsteadOfRewriting(t *testing.T) {
	f := newFixture(t)
	w := f.completed()
	admin := f.registerAdmin("anchor-operator")
	eventID, commitment := completionClaim(t, f, w)

	before := anchorAttempts(t, f, eventID)
	if len(before) == 0 {
		t.Fatalf("an anchored claim left no attempt row to retry")
	}
	// Stand in for the chain outage that would put a row in front of an operator: the claim
	// is unconfirmed and the newest attempt says why.
	stale := before[len(before)-1]
	if err := f.app.DB.Model(&models.ProvenanceEvent{}).Where("id = ?", eventID).
		Update("status", provenance.StatusFailed).Error; err != nil {
		t.Fatalf("mark the anchor failed: %v", err)
	}
	// The queue is what an operator sees, and the retryable flag follows the claim rather
	// than the attempt row.
	if row := anchorRow(t, f, admin.token, stale.ID); row["canRetry"] != true || row["eventStatus"] != provenance.StatusFailed {
		t.Fatalf("a failed claim was not offered for retry: %+v", row)
	}
	if err := f.app.DB.Model(&models.AnchorAttempt{}).Where("id = ?", stale.ID).
		Updates(map[string]any{"status": provenance.StatusFailed, "error": "submissions temporarily unavailable"}).Error; err != nil {
		t.Fatalf("mark the attempt failed: %v", err)
	}

	// requireAdmin runs before the handler, so a manager holding the same attempt id cannot
	// reach the queue at all.
	forbidden := f.call(http.MethodPost, "/api/v1/admin/anchors/"+stale.ID+"/retry", w.manager.token,
		map[string]any{"password": testPassword})
	if forbidden.status != http.StatusForbidden {
		t.Fatalf("a manager retried an anchor submission: %d %s", forbidden.status, forbidden.raw)
	}

	refused := f.call(http.MethodPost, "/api/v1/admin/anchors/"+stale.ID+"/retry", admin.token,
		map[string]any{"password": "not-the-operator-password"})
	if refused.status != http.StatusForbidden {
		t.Fatalf("status %d body %s", refused.status, refused.raw)
	}
	if len(anchorAttempts(t, f, eventID)) != len(before) {
		t.Fatalf("a refused step-up still submitted to the ledger")
	}

	retried := f.must(http.MethodPost, "/api/v1/admin/anchors/"+stale.ID+"/retry", admin.token,
		map[string]any{"password": testPassword}, http.StatusOK)
	after := anchorAttempts(t, f, eventID)
	if len(after) != len(before)+1 {
		t.Fatalf("retry left %d attempt rows, want %d", len(after), len(before)+1)
	}
	if after[len(after)-1].Attempt <= stale.Attempt {
		t.Fatalf("the appended attempt is numbered %d, not after %d", after[len(after)-1].Attempt, stale.Attempt)
	}
	if after[len(after)-1].Status != provenance.StatusAnchored {
		t.Fatalf("the appended attempt recorded %q, not the submission that succeeded",
			after[len(after)-1].Status)
	}
	var kept models.AnchorAttempt
	if err := f.app.DB.First(&kept, "id = ?", stale.ID).Error; err != nil {
		t.Fatalf("read the original attempt row: %v", err)
	}
	if kept.Status != provenance.StatusFailed {
		t.Fatalf("the retried attempt was rewritten from %q to %q", provenance.StatusFailed, kept.Status)
	}
	// The evidence did not change, so the commitment must not either: this is the same
	// invariant the manager-facing retry holds, now enforced on the admin path too.
	if got := retried.str("commitment"); got != commitment {
		t.Fatalf("the admin retry minted %s in place of %s", got, commitment)
	}
	if got := retried.str("eventId"); got != eventID {
		t.Fatalf("retry reported event %q rather than the claim the attempt belongs to", got)
	}
	if retried.str("status") != provenance.StatusAnchored {
		t.Fatalf("sandbox retry ended at %q: %s", retried.str("status"), retried.raw)
	}

	// Anchored is anchored. Re-running the same attempt now says so instead of queueing a
	// second submission for bytes the ledger already holds.
	again := f.call(http.MethodPost, "/api/v1/admin/anchors/"+stale.ID+"/retry", admin.token,
		map[string]any{"password": testPassword})
	if again.status != http.StatusConflict || !strings.Contains(string(again.raw), "nothing_to_retry") {
		t.Fatalf("retrying an anchored claim answered %d: %s", again.status, again.raw)
	}
	if len(anchorAttempts(t, f, eventID)) != len(before)+1 {
		t.Fatalf("a refused retry still appended an attempt row")
	}

	// The failed row survives as history and stops being offered: the claim underneath it is
	// anchored now, which is the only reason the console should refuse.
	if row := anchorRow(t, f, admin.token, stale.ID); row["canRetry"] != false ||
		row["eventStatus"] != provenance.StatusAnchored || row["status"] != provenance.StatusFailed {
		t.Fatalf("the superseded attempt row was rewritten or still offered: %+v", row)
	}
	added := anchorRow(t, f, admin.token, after[len(after)-1].ID)
	if added["status"] != provenance.StatusAnchored || added["activityId"] != w.activity {
		t.Fatalf("the appended attempt row is %+v", added)
	}
}
