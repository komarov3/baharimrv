package api

import (
	"encoding/json"
	"testing"

	"github.com/baharilink/baharimrv/internal/geo"
	"github.com/baharilink/baharimrv/internal/models"
	"gorm.io/datatypes"
	"gorm.io/driver/sqlite"
	"gorm.io/gorm"
)

func decodedKey(raw []byte, key string) (any, bool) {
	var m map[string]any
	if err := json.Unmarshal(raw, &m); err != nil {
		return nil, false
	}
	v, ok := m[key]
	return v, ok
}

func jsonMustMarshal(t *testing.T, v any) []byte {
	t.Helper()
	raw, err := json.Marshal(v)
	if err != nil {
		t.Fatal(err)
	}
	return raw
}

func TestBuildMonitoringRecordViewCarriesPlotCoordinateFlag(t *testing.T) {
	db, err := gorm.Open(sqlite.Open("file:monitoring_flag_view?mode=memory&cache=shared"), &gorm.Config{})
	if err != nil {
		t.Fatalf("open sqlite: %v", err)
	}
	if err := db.AutoMigrate(&models.Plot{}, &models.ConservationActivity{}, &models.EvidenceObject{}); err != nil {
		t.Fatalf("migrate: %v", err)
	}

	boundary := datatypes.JSON(`{"type":"Polygon","coordinates":[[[39.0,-4.001],[39.002,-4.001],[39.002,-3.999],[39.0,-3.999],[39.0,-4.001]]]}`)
	surveyed := models.Plot{
		ID: "plot-surveyed", ProjectID: "proj-1", SiteID: "site-1", Code: "P1",
		Latitude: -4.0, Longitude: 39.0, AreaHectares: "2.2", Boundary: boundary,
	}
	estimatedOnly := models.Plot{
		ID: "plot-estimated", ProjectID: "proj-1", SiteID: "site-1", Code: "P2",
		Latitude: -4.0, Longitude: 39.0, AreaHectares: "4",
	}
	for _, plot := range []models.Plot{surveyed, estimatedOnly} {
		if err := db.Create(&plot).Error; err != nil {
			t.Fatalf("insert plot: %v", err)
		}
	}
	if err := db.Create(&models.ConservationActivity{
		ID: "act-1", ProjectID: "proj-1", PlotID: "plot-surveyed", ManagerID: "mgr-1",
		ActivityType: "monitoring", Status: "in_progress",
	}).Error; err != nil {
		t.Fatalf("insert activity: %v", err)
	}

	r := &router{db: db}
	rec := models.MonitoringRecord{
		ID: "rec-1", ActivityID: "act-1", MonitorID: "mon-1",
		Latitude: -4.0, Longitude: 39.001, GPSAccuracyMeters: 12, CoordinateSource: "gps",
	}

	view := r.buildMonitoringRecordView(rec, r.plotReferenceForPlotID(surveyed.ID))
	if view.CoordinateFlagLevel != "ok" || view.PlotContainment != "inside" || view.PlotContainmentBasis != "surveyed_boundary" {
		t.Fatalf("unexpected inside-surveyed flag: %+v", view)
	}
	if view.CoordinateFlagLabel != "Inside surveyed plot boundary · GPS ±12 m" {
		t.Fatalf("unexpected label: %q", view.CoordinateFlagLabel)
	}

	mockRec := rec
	mockRec.LocationMocked = true
	mockView := r.buildMonitoringRecordView(mockRec, r.plotReferenceForPlotID(surveyed.ID))
	// The same coordinates, the same accuracy, the same provenance — and a different verdict, because
	// the phone said the fix was injected. The source stays "gps": the device reported GPS, and it
	// reported it was spoofed. Those are separate facts and collapsing them would lose one.
	if mockView.CoordinateFlagLevel != "warning" || mockView.CoordinateSource != "gps" {
		t.Fatalf("mocked gps should stay gps and become warning: %+v", mockView)
	}
	if mockView.CoordinateFlagLabel != "Device reported a mock location · Inside surveyed plot boundary · GPS ±12 m" {
		t.Fatalf("unexpected mock label: %q", mockView.CoordinateFlagLabel)
	}
	if !mockView.LocationMocked {
		t.Fatal("the view must carry the device's claim, not only the derived label")
	}
	var mockDecoded map[string]any
	if err := json.Unmarshal(jsonMustMarshal(t, mockView), &mockDecoded); err != nil {
		t.Fatal(err)
	}
	if got, ok := mockDecoded["locationMocked"]; !ok || got != true {
		t.Fatalf("expected locationMocked=true in the record JSON: %v", mockDecoded["locationMocked"])
	}
	// An unmocked record has to answer false rather than drop the key: someone reading the API must be
	// able to tell "the device said no" from "that build never asked".
	if got, ok := decodedKey(jsonMustMarshal(t, view), "locationMocked"); !ok || got != false {
		t.Fatalf("expected locationMocked=false for an ordinary record: %v present=%v", got, ok)
	}

	// Same coordinates resolved through the activity -> plot path used by the list endpoint.
	listRef := r.plotReferenceForActivity("act-1")
	if listRef.Basis != geo.BasisSurveyedBoundary {
		t.Fatalf("expected activity lookup to resolve surveyed plot, got %s", listRef.Basis)
	}

	// Manual coordinates inside the polygon must never get an "ok" review flag.
	manualRec := rec
	manualRec.CoordinateSource = "manual"
	manualView := r.buildMonitoringRecordView(manualRec, listRef)
	if manualView.CoordinateFlagLevel != "caution" {
		t.Fatalf("manual coordinates should be caution, got %s", manualView.CoordinateFlagLevel)
	}

	// Plot with only a centroid gets estimated_cell basis, never surveyed_boundary.
	estView := r.buildMonitoringRecordView(rec, r.plotReferenceForPlotID(estimatedOnly.ID))
	if estView.PlotContainmentBasis != "estimated_cell" || estView.CoordinateFlagLevel != "caution" {
		t.Fatalf("expected estimated cell caution, got %+v", estView)
	}

	// Missing plot geometry is reported honestly as none/unknown with null distance and still serializes the keys.
	missingView := r.buildMonitoringRecordView(rec, r.plotReferenceForPlotID("plot-missing"))
	raw, err := json.Marshal(missingView)
	if err != nil {
		t.Fatal(err)
	}
	var decoded map[string]any
	if err := json.Unmarshal(raw, &decoded); err != nil {
		t.Fatal(err)
	}
	for _, key := range []string{"coordinateFlagLevel", "plotContainment", "plotContainmentBasis", "distanceOutsideMeters", "coordinateFlagLabel"} {
		if _, ok := decoded[key]; !ok {
			t.Fatalf("expected JSON key %q in monitoring record payload", key)
		}
	}
	if decoded["plotContainment"] != "unknown" || decoded["plotContainmentBasis"] != "none" || decoded["distanceOutsideMeters"] != nil {
		t.Fatalf("unexpected missing-plot JSON: %v", decoded)
	}
}
