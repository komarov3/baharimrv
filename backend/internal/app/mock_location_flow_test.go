package app_test

import (
	"encoding/json"
	"net/http"
	"strings"
	"testing"

	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
)

func TestMockLocationSurvivesSyncAndEscalatesTheReviewFlag(t *testing.T) {
	f := newFixture(t)
	w := f.newWork()

	// The realistic spoof: the device claims GPS *and* admits the fix was injected.
	mock := w.record(uuid.NewString(), 92)
	mock["location"].(map[string]any)["source"] = "gps"
	mock["location"].(map[string]any)["mocked"] = true
	accepted := firstResult(t, f.sync(w, mock))
	if accepted["status"] != models.SyncSubmitted {
		t.Fatalf("a mocked record is still a valid record: %v", accepted)
	}
	recordID, _ := accepted["monitoringRecordId"].(string)

	var stored models.MonitoringRecord
	if err := f.app.DB.First(&stored, "id = ?", recordID).Error; err != nil {
		t.Fatalf("read the stored record: %v", err)
	}
	if !stored.LocationMocked {
		t.Fatal("location.mocked never reached the stored record")
	}
	// Provenance is what the device said it used, not whether the device was honest. Collapsing the
	// two would report a spoofed GPS fix as if it had never claimed GPS at all.
	if stored.CoordinateSource != "gps" {
		t.Fatalf("the source must stay what the device reported: %q", stored.CoordinateSource)
	}

	// Re-uploading the identical payload has to stay idempotent. location_mocked sits outside the
	// content commitment so records stored before the column cannot come back as conflicts.
	again := firstResult(t, f.sync(w, mock))
	if again["status"] != models.SyncSubmitted || again["monitoringRecordId"] != recordID {
		t.Fatalf("re-uploading a mocked record must be idempotent: %v", again)
	}

	// The control differs from the mocked record in exactly one field.
	plain := w.record(uuid.NewString(), 88)
	plain["location"].(map[string]any)["source"] = "gps"
	plainID, _ := firstResult(t, f.sync(w, plain))["monitoringRecordId"].(string)

	listed := f.must(http.MethodGet, "/api/v1/activities/"+w.activity+"/monitoring-records", w.manager.token, nil, http.StatusOK)
	var views []map[string]any
	if err := json.Unmarshal(listed.raw, &views); err != nil {
		t.Fatalf("decode the record list: %v (%s)", err, listed.raw)
	}
	byID := map[string]map[string]any{}
	for _, view := range views {
		byID[view["id"].(string)] = view
	}

	mockView := byID[recordID]
	if mockView == nil {
		t.Fatalf("the mocked record is missing from the manager list: %s", listed.raw)
	}
	if mockView["coordinateFlagLevel"] != "warning" {
		t.Fatalf("a mocked fix must surface as warning to the reviewer, got %v", mockView["coordinateFlagLevel"])
	}
	if mockView["locationMocked"] != true {
		t.Fatalf("the list must carry the device's own claim, got %v", mockView["locationMocked"])
	}
	label, _ := mockView["coordinateFlagLabel"].(string)
	if !strings.HasPrefix(label, "Device reported a mock location · ") {
		t.Fatalf("unexpected label: %q", label)
	}
	if !strings.Contains(label, "GPS") {
		t.Fatalf("the mock notice adds to the reason, it does not replace it: %q", label)
	}

	// The control record: same activity, same plot, no claim. It answers false rather than dropping
	// the key, so "not mocked" and "this build never asked" stay distinguishable in the API.
	plainView := byID[plainID]
	if plainView == nil {
		t.Fatalf("the control record is missing from the manager list: %s", listed.raw)
	}
	if value, ok := plainView["locationMocked"]; !ok || value != false {
		t.Fatalf("an ordinary record must answer locationMocked=false: %v present=%v", value, ok)
	}
	if plainView["coordinateFlagLevel"] == "warning" {
		t.Fatalf("the control record inherited the mock escalation: %v", plainView["coordinateFlagLevel"])
	}
}
