package mrv

import (
	"testing"

	"github.com/baharilink/baharimrv/internal/models"
)

// The content commitment is what makes a re-upload idempotent (monitoring.go compares it before
// writing anything), so a field outside it cannot turn every record already synced into a
// SyncConflict when its phone reconnects. location_mocked is kept outside on purpose, and this test is
// what keeps that a decision rather than an accident.
func TestContentCommitmentIgnoresTheMockFlagOnPurpose(t *testing.T) {
	activity := models.ConservationActivity{ID: "act-1", ProjectID: "proj-1", MethodologyVersion: "VM0003 v3.0"}
	manifest := []byte(`[]`)

	base := Payload{
		ClientID: "client-1", ActivityID: "act-1", PlotID: "plot-1",
		MethodologyVersion: "VM0003 v3.0", SchemaVersion: "1",
		Location:     Location{Latitude: -4.0, Longitude: 39.001, AccuracyMetres: 12, Source: "gps"},
		AliveCount:   40,
		PlantedCount: 50, AverageHeightMetres: "1.2", Species: `["Rhizophora mucronata"]`,
		Observations: "even stand", Attestation: Attestation{Statement: "I recorded this myself"},
	}

	honest, err := contentCommitment(base, activity, manifest, "1.2000")
	if err != nil {
		t.Fatalf("commitment: %v", err)
	}
	base.Location.Mocked = true
	mocked, err := contentCommitment(base, activity, manifest, "1.2000")
	if err != nil {
		t.Fatalf("commitment: %v", err)
	}
	if honest != mocked {
		t.Fatalf("the mock flag must not change the commitment; that would invalidate every record "+
			"stored before the column existed: %s vs %s", honest, mocked)
	}

	// The geometry the commitment does cover still has to move it.
	base.Location.Latitude = -4.5
	moved, err := contentCommitment(base, activity, manifest, "1.2000")
	if err != nil {
		t.Fatalf("commitment: %v", err)
	}
	if moved == honest {
		t.Fatal("changing latitude must change the commitment")
	}
}
