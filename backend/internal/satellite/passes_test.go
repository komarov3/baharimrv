package satellite

import (
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
	"gorm.io/gorm"
)

// PredictPasses is the only place in the product that states a date the satellite has
// not yet been asked for. Nothing about a forecast can be verified against reality, so
// what these tests pin is the claim that *is* checkable: live mode invents no window,
// and every invented window says in the row the UI renders that it is synthetic. Those
// two properties are the whole of what "placeholder, labelled honestly" can mean once it
// is shipped, and neither was tested before this file.

func seedPassPlot(t *testing.T, db *gorm.DB, projectID, siteID string) {
	t.Helper()
	now := time.Now().UTC()
	plot := models.Plot{
		ID: uuid.NewString(), ProjectID: projectID, SiteID: siteID, Code: "P-pass",
		Latitude: -3.6404, Longitude: 39.8364, AreaHectares: "0.500000", CreatedAt: now, UpdatedAt: now,
	}
	if err := db.Create(&plot).Error; err != nil {
		t.Fatalf("seed plot: %v", err)
	}
}

func passesIn(t *testing.T, s *Service, projectID, mission string, from time.Time, days int) []Pass {
	t.Helper()
	passes, err := s.PredictPasses(projectID, mission, from, from.AddDate(0, 0, days))
	if err != nil {
		t.Fatalf("predict passes: %v", err)
	}
	return passes
}

func countType(passes []Pass, want string) int {
	n := 0
	for _, pass := range passes {
		if pass.PassType == want {
			n++
		}
	}
	return n
}

func TestLiveModeForecastsNoWindowAtAll(t *testing.T) {
	db, projectID, siteID := openAOIDatabase(t)
	seedPassPlot(t, db, projectID, siteID)
	from := time.Date(2026, 12, 1, 6, 0, 0, 0, time.UTC)

	passes := passesIn(t, NewService(db, Options{Mode: ModeLive}), projectID, "S2", from, 60)

	if len(passes) != 1 {
		t.Fatalf("live mode returned %d rows, want the single honest refusal: %+v", len(passes), passes)
	}
	pass := passes[0]
	if pass.PassType != "unavailable" || pass.AdapterMode != "unavailable" {
		t.Errorf("live pass = %s/%s, want unavailable/unavailable", pass.PassType, pass.AdapterMode)
	}
	if !pass.WindowStart.IsZero() || !pass.WindowEnd.IsZero() {
		t.Errorf("live mode invented an acquisition window: %s to %s", pass.WindowStart, pass.WindowEnd)
	}
	if pass.AcquiredAt != nil || pass.SceneID != "" {
		t.Errorf("live mode invented a scene: %v %q", pass.AcquiredAt, pass.SceneID)
	}
	if pass.CoveragePct != 0 {
		t.Errorf("live mode invented coverage: %v%%", pass.CoveragePct)
	}
	if !strings.Contains(pass.StatusDetail, "not configured") {
		t.Errorf("status detail hides that no provider is wired: %q", pass.StatusDetail)
	}
}

func TestSandboxForecastLabelsEveryRowItInvents(t *testing.T) {
	db, projectID, siteID := openAOIDatabase(t)
	seedPassPlot(t, db, projectID, siteID)
	from := time.Date(2026, 12, 1, 6, 0, 0, 0, time.UTC)

	// Options{} and ModeSandbox are the same reader: an unset mode is not live, and the
	// sandbox branch is what a demo deployment shows.
	for _, opts := range []Options{{}, {Mode: ModeSandbox}} {
		passes := passesIn(t, NewService(db, opts), projectID, "S2", from, 60)
		if len(passes) != 4 {
			t.Fatalf("mode %q returned %d rows, want 1 processed and 3 predicted: %+v", opts.Mode, len(passes), passes)
		}
		if got := countType(passes, "predicted"); got != 3 {
			t.Errorf("mode %q predicted %d rows, want 3", opts.Mode, got)
		}
		for _, pass := range passes {
			if strings.Contains(strings.ToLower(pass.AdapterMode), "live") {
				t.Errorf("synthetic row is labelled %s: %+v", pass.AdapterMode, pass)
			}
			if pass.AdapterMode != ModeSandbox {
				t.Errorf("synthetic row adapterMode = %q, want %q", pass.AdapterMode, ModeSandbox)
			}
		}

		first := passes[0]
		if first.PassType != "processed" || first.ID != "sandbox-last-S2" {
			t.Errorf("first row = %s/%s, want the processed synthetic scene", first.PassType, first.ID)
		}
		if !strings.Contains(first.StatusDetail, "Not live satellite imagery.") {
			t.Errorf("the synthetic scene does not say so: %q", first.StatusDetail)
		}
		if !strings.HasPrefix(first.SceneID, "sandbox-scene-S2-") {
			t.Errorf("scene id does not identify itself as synthetic: %q", first.SceneID)
		}
		if first.AcquiredAt == nil || !first.AcquiredAt.Equal(from.Add(-24*time.Hour)) {
			t.Errorf("synthetic scene acquired at %v, want one day before the window", first.AcquiredAt)
		}
		if got := first.WindowEnd.Sub(first.WindowStart); got != 15*time.Minute {
			t.Errorf("synthetic scene window = %v, want 15m", got)
		}
		if first.CoveragePct != 88.0 || first.CloudCoverPct == nil || *first.CloudCoverPct != 42.0 {
			t.Errorf("synthetic constants moved without a decision: coverage %v, cloud %v",
				first.CoveragePct, first.CloudCoverPct)
		}

		predicted := passes[1:]
		for i, pass := range predicted {
			if pass.PassType != "predicted" {
				t.Fatalf("row %d is %s, want predicted", i+1, pass.PassType)
			}
			if !strings.Contains(pass.StatusDetail, "Not a confirmed acquisition.") {
				t.Errorf("forecast %d does not say so: %q", i, pass.StatusDetail)
			}
			if pass.AcquiredAt != nil || pass.SceneID != "" || pass.CloudCoverPct != nil {
				t.Errorf("forecast %d presents captured data it cannot have: %+v", i, pass)
			}
			if got := pass.WindowEnd.Sub(pass.WindowStart); got != 15*time.Minute {
				t.Errorf("forecast %d window = %v, want 15m", i, got)
			}
			if pass.CoveragePct != 90.0 {
				t.Errorf("forecast %d coverage = %v, want the synthetic 90", i, pass.CoveragePct)
			}
			if pass.ID != "sandbox-predicted-S2-"+strconv.Itoa(i) {
				t.Errorf("forecast %d id = %q", i, pass.ID)
			}
		}
		for i := 1; i < len(predicted); i++ {
			gap := predicted[i].WindowStart.Sub(predicted[i-1].WindowStart)
			if gap != 5*24*time.Hour {
				t.Errorf("S2 forecasts are %v apart, want the 5-day repeat cycle", gap)
			}
		}
		if predicted[0].WindowStart.Before(from) {
			t.Errorf("forecast starts before the requested window: %v < %v", predicted[0].WindowStart, from)
		}
	}
}

func TestSandboxStopsForecastingAtTheEndOfTheWindow(t *testing.T) {
	db, projectID, siteID := openAOIDatabase(t)
	seedPassPlot(t, db, projectID, siteID)
	from := time.Date(2026, 12, 1, 6, 0, 0, 0, time.UTC)

	passes := passesIn(t, NewService(db, Options{Mode: ModeSandbox}), projectID, "S2", from, 3)

	if got := countType(passes, "predicted"); got != 1 {
		t.Fatalf("a 3-day window returned %d forecasts, want only the one that fits", got)
	}
	to := from.AddDate(0, 0, 3)
	for _, pass := range passes {
		if pass.PassType == "predicted" && pass.WindowStart.After(to) {
			t.Errorf("forecast %v is outside the requested window ending %v", pass.WindowStart, to)
		}
	}
}

func TestMissionIsNormalisedRatherThanGuessed(t *testing.T) {
	db, projectID, siteID := openAOIDatabase(t)
	seedPassPlot(t, db, projectID, siteID)
	from := time.Date(2026, 12, 1, 6, 0, 0, 0, time.UTC)
	service := NewService(db, Options{Mode: ModeSandbox})

	// Anything that is not S1 or S2 is reported as S2, so an unvalidated mission string
	// from a handler cannot produce rows that name a mission no sensor flies.
	for _, mission := range []string{"S2", "s2", "Sentinel-2", "", "S3", "  "} {
		passes := passesIn(t, service, projectID, mission, from, 60)
		for _, pass := range passes {
			if pass.Mission != "S2" {
				t.Errorf("mission %q produced a row naming %q", mission, pass.Mission)
			}
		}
	}

	s1 := passesIn(t, service, projectID, " s1 ", from, 60)
	for _, pass := range s1 {
		if pass.Mission != "S1" {
			t.Errorf("mission \" s1 \" produced a row naming %q", pass.Mission)
		}
	}
	if s1[0].CloudCoverPct == nil || *s1[0].CloudCoverPct != 18.0 {
		t.Errorf("S1 cloud cover = %v, want the 18 the sandbox declares", s1[0].CloudCoverPct)
	}
	predicted := s1[1:]
	if len(predicted) != 3 {
		t.Fatalf("S1 returned %d forecasts, want 3", len(predicted))
	}
	if gap := predicted[1].WindowStart.Sub(predicted[0].WindowStart); gap != 6*24*time.Hour {
		t.Errorf("S1 forecasts are %v apart, want the 6-day repeat cycle", gap)
	}
}

func TestProjectWithoutPlotsForecastsNothing(t *testing.T) {
	db, projectID, _ := openAOIDatabase(t)
	from := time.Date(2026, 12, 1, 6, 0, 0, 0, time.UTC)

	for _, mode := range []string{"", ModeSandbox, ModeLive} {
		passes := passesIn(t, NewService(db, Options{Mode: mode}), projectID, "S2", from, 60)
		if len(passes) != 1 {
			t.Fatalf("mode %q without plots returned %d rows: %+v", mode, len(passes), passes)
		}
		pass := passes[0]
		if pass.PassType != "unavailable" || countType(passes, "predicted") != 0 {
			t.Errorf("mode %q without plots returned %s", mode, pass.PassType)
		}
		if !strings.Contains(pass.StatusDetail, "No project plots/AOI") {
			t.Errorf("mode %q hides the reason: %q", mode, pass.StatusDetail)
		}
		if !pass.WindowStart.IsZero() || !pass.WindowEnd.IsZero() {
			t.Errorf("mode %q invented a window for a project with no geometry", mode)
		}
		// The refusal carries the configured mode rather than "unavailable": it is a true
		// statement about the adapter and PassType already says there is nothing to show.
		if pass.AdapterMode != mode {
			t.Errorf("mode %q reported adapterMode %q", mode, pass.AdapterMode)
		}
	}
}

func TestLatestPassPrefersTheSceneAndTheCallerStillReadsPassType(t *testing.T) {
	db, projectID, siteID := openAOIDatabase(t)
	seedPassPlot(t, db, projectID, siteID)

	pass, ok, err := NewService(db, Options{Mode: ModeSandbox}).LatestPass(projectID, "S2")
	if err != nil || !ok {
		t.Fatalf("latest pass = %v, %v, %v", pass, ok, err)
	}
	if pass.PassType != "processed" {
		t.Errorf("sandbox latest pass = %q, want the synthetic scene ahead of the forecasts", pass.PassType)
	}
	if !strings.Contains(pass.StatusDetail, "Not live satellite imagery.") {
		t.Errorf("the row a dashboard would headline is unlabelled: %q", pass.StatusDetail)
	}

	// Live mode has no scene, and LatestPass still returns ok=true with the refusal row.
	// Any caller that treats ok as "there is imagery" would be wrong; the contract is the
	// PassType, and this pins that it is "unavailable" rather than an empty window.
	livePass, liveOK, err := NewService(db, Options{Mode: ModeLive}).LatestPass(projectID, "S2")
	if err != nil {
		t.Fatalf("live latest pass: %v", err)
	}
	if !liveOK || livePass.PassType != "unavailable" {
		t.Errorf("live latest pass = %+v, ok %v", livePass, liveOK)
	}
	if !livePass.WindowStart.IsZero() {
		t.Errorf("live latest pass carries an invented window: %v", livePass.WindowStart)
	}
}
