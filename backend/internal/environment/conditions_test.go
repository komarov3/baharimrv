package environment

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func TestDeriveTideState(t *testing.T) {
	now := time.Date(2026, 12, 30, 7, 30, 0, 0, time.UTC)
	// Build a sinusoidal tidal curve: high at 05:00 (+1.4), low at 11:00 (-0.6), high at 17:30 (+1.5).
	base := time.Date(2026, 12, 30, 0, 0, 0, 0, time.UTC)
	hourlyTimes := make([]string, 25)
	hourlyVals := make([]*float64, 25)
	curve := []float64{
		-0.4, -0.1, 0.4, 0.9, 1.3, 1.4, 1.2, 0.8, 0.3, -0.2, -0.55, -0.62,
		-0.45, -0.1, 0.3, 0.8, 1.25, 1.42, 1.38, 1.1, 0.7, 0.3, -0.05, -0.35, -0.45,
	}
	for i := range hourlyTimes {
		hourlyTimes[i] = base.Add(time.Duration(i) * time.Hour).Format("2006-01-02T15:04")
		v := curve[i]
		hourlyVals[i] = &v
	}

	state, trend, label, mins := DeriveTideState(1.1, hourlyTimes, hourlyVals, now)
	if trend != "falling" || state != "Falling tide (ebb)" || label != "low water" || mins == nil || *mins < 180 || *mins > 280 {
		t.Fatalf("expected falling tide toward low water ~3h away, got state=%q trend=%q label=%q mins=%v", state, trend, label, mins)
	}

	// 03:00 is close to high water at 05:00 (2h away -> rising), 04:30 is 30 min away -> slack high.
	earlyNow := time.Date(2026, 12, 30, 4, 30, 0, 0, time.UTC)
	state, trend, label, mins = DeriveTideState(1.38, hourlyTimes, hourlyVals, earlyNow)
	if state != "High tide (slack)" || trend != "slack" || label != "high water" || mins == nil || *mins > 45 {
		t.Fatalf("expected high tide slack near 05:00 peak, got state=%q trend=%q label=%q mins=%v", state, trend, label, mins)
	}

	// Sparse hourly data must not panic and returns honest empty state.
	state, _, _, _ = DeriveTideState(0.2, []string{"2026-12-30T07:00"}, []*float64{nil}, now)
	if state != "" {
		t.Fatalf("expected empty state on missing hourly points, got %q", state)
	}
}

func TestFetchLiveAndPartialOutage(t *testing.T) {
	now := time.Date(2026, 12, 30, 7, 30, 0, 0, time.UTC)
	var weatherCalls atomic.Int32
	weatherOK := atomic.Bool{}
	weatherOK.Store(true)

	weatherSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		weatherCalls.Add(1)
		if r.URL.Query().Get("current") == "" || r.URL.Query().Get("latitude") == "" {
			w.WriteHeader(http.StatusBadRequest)
			return
		}
		if !weatherOK.Load() {
			w.WriteHeader(http.StatusServiceUnavailable)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"current":{"time":"2026-12-30T07:30","temperature_2m":29.2,"relative_humidity_2m":78,"precipitation":0,"weather_code":2,"wind_speed_10m":11.2,"surface_pressure":1012.4,"cloud_cover":50}}`))
	}))
	defer weatherSrv.Close()

	marineSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hourly := []string{}
		vals := []string{}
		base := time.Date(2026, 12, 30, 0, 0, 0, 0, time.UTC)
		curve := []float64{-0.4, -0.1, 0.4, 0.9, 1.3, 1.4, 1.2, 0.8, 0.3, -0.2, -0.55, -0.62, -0.45, -0.1, 0.3, 0.8, 1.25, 1.42, 1.38, 1.1, 0.7, 0.3, -0.05, -0.35}
		for i := range curve {
			hourly = append(hourly, fmt.Sprintf("%q", base.Add(time.Duration(i)*time.Hour).Format("2006-01-02T15:04")))
			vals = append(vals, fmt.Sprintf("%.2f", curve[i]))
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = fmt.Fprintf(w, `{"current":{"time":"2026-12-30T07:30","sea_level_height_msl":0.74,"wave_height":0.66,"sea_surface_temperature":29.6},"hourly":{"time":[%s],"sea_level_height_msl":[%s]}}`, strings.Join(hourly, ","), strings.Join(vals, ","))
	}))
	defer marineSrv.Close()

	svc := NewService(Options{WeatherBaseURL: weatherSrv.URL, MarineBaseURL: marineSrv.URL, Now: func() time.Time { return now }})
	cond, err := svc.Fetch(context.Background(), -3.63, 39.85, "plot-1")
	if err != nil {
		t.Fatalf("Fetch failed: %v", err)
	}
	if cond.Weather == nil || cond.Weather.TemperatureC == nil || *cond.Weather.TemperatureC != 29.2 {
		t.Fatalf("expected live temperature 29.2, got %+v", cond.Weather)
	}
	if cond.Weather.Source != "open-meteo" || cond.Tide == nil || cond.Tide.Source != "open-meteo" {
		t.Fatalf("expected open-meteo sources, got %+v / %+v", cond.Weather, cond.Tide)
	}
	if cond.Tide.Trend != "rising" && cond.Tide.Trend != "falling" {
		// At 07:30 curve between 07:00 (0.8) and 08:00 (0.3) is falling toward 11:00 low
		t.Fatalf("unexpected tide trend: %+v", cond.Tide)
	}
	if cond.TideSummary == "" || cond.WeatherSummary == "" {
		t.Fatalf("expected non-empty summaries, got %q / %q", cond.WeatherSummary, cond.TideSummary)
	}
	if strings.Contains(strings.ToLower(cond.WeatherSummary+cond.TideSummary), "sandbox") {
		t.Fatal("summaries must never say sandbox")
	}

	// Cached: a second fetch with another plotID at same coords reuses upstream result.
	cond2, err := svc.Fetch(context.Background(), -3.63, 39.85, "plot-2")
	if err != nil || cond2.PlotID != "plot-2" || weatherCalls.Load() != 1 {
		t.Fatalf("expected cache hit with plot-2, calls=%d err=%v", weatherCalls.Load(), err)
	}

	// Partial outage: weather fails, tide still returned and weather stays nil.
	svcNoCache := NewService(Options{WeatherBaseURL: weatherSrv.URL, MarineBaseURL: marineSrv.URL, Now: func() time.Time { return now }})
	weatherOK.Store(false)
	condPartial, err := svcNoCache.Fetch(context.Background(), -3.7, 39.9, "")
	if err != nil {
		t.Fatalf("partial outage should not fail whole fetch: %v", err)
	}
	if condPartial.Weather != nil || condPartial.WeatherSummary != "" {
		t.Fatalf("weather must be nil on upstream outage, got %+v", condPartial.Weather)
	}
	if condPartial.Tide == nil || condPartial.TideSummary == "" {
		t.Fatal("tide should still be populated during weather outage")
	}
	if len(condPartial.Notes) < 2 {
		t.Fatalf("expected outage + datum notes, got %v", condPartial.Notes)
	}

	// Both fail: returns error and nil components.
	svcBothDown := NewService(Options{WeatherBaseURL: "http://127.0.0.1:1/nope", MarineBaseURL: "http://127.0.0.1:1/nope", Now: func() time.Time { return now }})
	if _, err := svcBothDown.Fetch(context.Background(), -3.6, 39.8, ""); err == nil {
		t.Fatal("expected error when both upstreams are unreachable")
	}
}

func TestFetchRejectsInvalidCoordinates(t *testing.T) {
	svc := NewService(Options{})
	if _, err := svc.Fetch(context.Background(), 120, 39.8, ""); err == nil {
		t.Fatal("expected error for latitude > 90")
	}
}

func TestConditionsJSONShape(t *testing.T) {
	v := 27.5
	b, err := json.Marshal(Weather{TemperatureC: &v, Source: "open-meteo"})
	if err != nil || !strings.Contains(string(b), `"temperatureC":27.5`) {
		t.Fatalf("unexpected weather json: %s (%v)", b, err)
	}
}
