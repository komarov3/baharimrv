package geo

import (
	"math"
	"testing"
)

const flagTestPolygon = `{"type":"Polygon","coordinates":[[[39.0,-4.001],[39.002,-4.001],[39.002,-3.999],[39.0,-3.999],[39.0,-4.001]]]}`

// 100 m north of the polygon's north edge (-3.999).
var latOutsideNorth = -3.999 + 100.0/111320.0

func TestBuildPlotReferencePrefersSurveyedBoundary(t *testing.T) {
	ref := BuildPlotReference([]byte(flagTestPolygon), -4.0, 39.0, "1.5")
	if ref.Basis != BasisSurveyedBoundary || len(ref.Ring) != 5 {
		t.Fatalf("expected surveyed boundary reference, got %+v", ref)
	}
}

func TestBuildPlotReferenceEstimatedCellAndNone(t *testing.T) {
	// Invalid GeoJSON boundary falls back to estimated cell, never labelled surveyed.
	badJSON := []byte(`{"type":"Polygon","coordinates":[]}`)
	ref := BuildPlotReference(badJSON, -4.0, 39.0, "4")
	if ref.Basis != BasisEstimatedCell || len(ref.Ring) != 5 {
		t.Fatalf("expected estimated cell reference, got %+v", ref)
	}
	side := (ref.Ring[3][1] - ref.Ring[0][1]) * MetresPerDegreeLat
	if math.Abs(side-200) > 0.5 {
		t.Fatalf("expected 200 m side for 4 ha, got %f", side)
	}

	none := BuildPlotReference(nil, -4.0, 39.0, "")
	if none.Basis != BasisNone || none.Ring != nil {
		t.Fatalf("expected no reference for missing area, got %+v", none)
	}
	none = BuildPlotReference(nil, 95, 39.0, "4")
	if none.Basis != BasisNone {
		t.Fatalf("expected no reference for out-of-range centroid, got %+v", none)
	}
}

func TestDistanceOutsideRingMetres(t *testing.T) {
	ring, err := ParsePolygon([]byte(flagTestPolygon))
	if err != nil {
		t.Fatal(err)
	}
	if d := DistanceOutsideRingMetres(ring, -4.0, 39.001); d != 0 {
		t.Fatalf("inside point distance = %f, want 0", d)
	}
	d := DistanceOutsideRingMetres(ring, -3.999+100.0/111320.0, 39.001)
	if math.Abs(d-100) > 2 {
		t.Fatalf("expected ~100 m north of boundary, got %f", d)
	}
}

func TestEvaluateCoordinateFlagParityTable(t *testing.T) {
	surveyed := BuildPlotReference([]byte(flagTestPolygon), -4.0, 39.0, "2.2")
	// 4 ha square centred on (-4, 39) -> half-side 100 m (~0.0008983 deg lat).
	estimated := BuildPlotReference(nil, -4.0, 39.0, "4")
	empty := BuildPlotReference(nil, 0, 0, "")

	cases := []struct {
		name        string
		ref         PlotReference
		lat, lon    float64
		acc         float64
		source      string
		wantLevel   string
		wantCont    string
		wantBasis   string
		wantDistNil bool
		wantLabel   string
	}{
		{
			name: "inside surveyed with good satellite gps is ok",
			ref:  surveyed, lat: -4.0, lon: 39.001, acc: 12, source: "gps",
			wantLevel: "ok", wantCont: "inside", wantBasis: "surveyed_boundary",
			wantLabel: "Inside surveyed plot boundary · GPS ±12 m",
		},
		{
			name: "outside surveyed boundary reports rounded metres and warns",
			ref:  surveyed, lat: latOutsideNorth, lon: 39.001, acc: 18, source: "gps",
			wantLevel: "warning", wantCont: "outside", wantBasis: "surveyed_boundary",
			wantLabel: "~100 m outside surveyed plot boundary · GPS ±18 m",
		},
		{
			name: "inside surveyed with coarse gps is caution",
			ref:  surveyed, lat: -4.0, lon: 39.001, acc: 50, source: "gps",
			wantLevel: "caution", wantCont: "inside", wantBasis: "surveyed_boundary",
			wantLabel: "Inside surveyed plot boundary · GPS ±50 m",
		},
		{
			name: "inside surveyed with very poor accuracy warns",
			ref:  surveyed, lat: -4.0, lon: 39.001, acc: 150, source: "gps",
			wantLevel: "warning", wantCont: "inside", wantBasis: "surveyed_boundary",
			wantLabel: "Inside surveyed plot boundary · GPS ±150 m",
		},
		{
			name: "inside surveyed with manual source never ok",
			ref:  surveyed, lat: -4.0, lon: 39.001, acc: 10, source: "manual",
			wantLevel: "caution", wantCont: "inside", wantBasis: "surveyed_boundary",
			wantLabel: "Inside surveyed plot boundary · Manual coordinates (unverified, reported ±10 m)",
		},
		{
			name: "inside surveyed with network source never ok",
			ref:  surveyed, lat: -4.0, lon: 39.001, acc: 15, source: "network",
			wantLevel: "caution", wantCont: "inside", wantBasis: "surveyed_boundary",
			wantLabel: "Inside surveyed plot boundary · Network location ±15 m (not satellite GPS)",
		},
		{
			name: "inside estimated cell is caution and names no surveyed boundary",
			ref:  estimated, lat: -4.0, lon: 39.0, acc: 12, source: "gps",
			wantLevel: "caution", wantCont: "inside", wantBasis: "estimated_cell",
			wantLabel: "Inside estimated plot cell (no surveyed boundary) · GPS ±12 m",
		},
		{
			name: "outside estimated cell warns softly as caution",
			ref:  estimated, lat: -4.0 + 0.0018, lon: 39.0, acc: 12, source: "gps",
			wantLevel: "caution", wantCont: "outside", wantBasis: "estimated_cell",
			wantLabel: "~100 m outside estimated plot cell (no surveyed boundary) · GPS ±12 m",
		},
		{
			name: "missing plot geometry is unknown containment caution",
			ref:  empty, lat: -4.0, lon: 39.0, acc: 12, source: "gps",
			wantLevel: "caution", wantCont: "unknown", wantBasis: "none", wantDistNil: true,
			wantLabel: "Plot containment unknown (no boundary or pin) · GPS ±12 m",
		},
		{
			name: "out of range coordinates cannot check containment",
			ref:  surveyed, lat: 91.0, lon: 39.0, acc: 10, source: "gps",
			wantLevel: "warning", wantCont: "unknown", wantBasis: "surveyed_boundary", wantDistNil: true,
			wantLabel: "Coordinates unrecorded or invalid — cannot check plot containment",
		},
		{
			name: "unrecorded source with valid coords states provenance",
			ref:  surveyed, lat: -4.0, lon: 39.001, acc: 12, source: "unrecorded",
			wantLevel: "caution", wantCont: "inside", wantBasis: "surveyed_boundary",
			wantLabel: "Inside surveyed plot boundary · Location source unrecorded",
		},
		{
			name: "zero accuracy is treated as unrecorded",
			ref:  surveyed, lat: -4.0, lon: 39.001, acc: 0, source: "gps",
			wantLevel: "caution", wantCont: "inside", wantBasis: "surveyed_boundary",
			wantLabel: "Inside surveyed plot boundary · GPS accuracy unrecorded",
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			got := EvaluateCoordinateFlag(tc.ref, tc.lat, tc.lon, tc.acc, tc.source)
			if got.Level != tc.wantLevel || got.Containment != tc.wantCont || got.ContainmentBasis != tc.wantBasis {
				t.Fatalf("unexpected classification: %+v", got)
			}
			if tc.wantDistNil && got.DistanceOutsideMeters != nil {
				t.Fatalf("expected nil distance, got %v", *got.DistanceOutsideMeters)
			}
			if !tc.wantDistNil {
				if got.DistanceOutsideMeters == nil {
					t.Fatalf("expected non-nil distance")
				}
				if got.Containment == ContainmentOutside && *got.DistanceOutsideMeters <= 0 {
					t.Fatalf("outside distance must be positive, got %v", *got.DistanceOutsideMeters)
				}
			}
			if got.Label != tc.wantLabel {
				t.Fatalf("label mismatch:\n got: %s\nwant: %s", got.Label, tc.wantLabel)
			}
		})
	}
}

func TestApplyMockLocationEscalatesAndNeverSoftens(t *testing.T) {
	ok := CoordinateFlag{Level: CoordinateFlagOK, Label: "Inside surveyed plot boundary · GPS ±12 m"}
	got := ApplyMockLocation(ok)
	if got.Level != CoordinateFlagWarning {
		t.Fatalf("an ok flag with a mocked fix must surface as warning, got %s", got.Level)
	}
	want := "Device reported a mock location · Inside surveyed plot boundary · GPS ±12 m"
	if got.Label != want {
		t.Fatalf("label:\n got %q\nwant %q", got.Label, want)
	}

	// A warning keeps its own reason; the mock notice goes in front rather than replacing it.
	outside := CoordinateFlag{Level: CoordinateFlagWarning, Label: "~100 m outside surveyed plot boundary · GPS ±18 m"}
	got = ApplyMockLocation(outside)
	if got.Level != CoordinateFlagWarning || got.Label != "Device reported a mock location · "+outside.Label {
		t.Fatalf("warning escalation: %+v", got)
	}

	// Idempotent: applying it twice cannot stack the prefix or wander away from warning.
	twice := ApplyMockLocation(ApplyMockLocation(ok))
	if twice.Label != want || twice.Level != CoordinateFlagWarning {
		t.Fatalf("double application changed the result: %+v", twice)
	}
}

func TestEvaluateCoordinateFlagOutsideDistanceRounded(t *testing.T) {
	surveyed := BuildPlotReference([]byte(flagTestPolygon), -4.0, 39.0, "2.2")
	// ~120 m north of north edge: 120/111320 = 0.00107797 deg.
	got := EvaluateCoordinateFlag(surveyed, -3.999+120.0/111320.0, 39.001, 18, "gps")
	if got.DistanceOutsideMeters == nil || *got.DistanceOutsideMeters != 120 {
		t.Fatalf("expected 120 m rounded distance, got %+v", got.DistanceOutsideMeters)
	}
	if got.Label != "~120 m outside surveyed plot boundary · GPS ±18 m" {
		t.Fatalf("unexpected label: %s", got.Label)
	}
}
