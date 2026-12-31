package app_test

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
)

func TestProjectEnvironmentalConditionsAndNoSandboxConstants(t *testing.T) {
	weatherOK := atomic.Bool{}
	weatherOK.Store(true)
	var gotWeatherQuery atomic.Value
	var gotMarineQuery atomic.Value

	wSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotWeatherQuery.Store(r.URL.Query())
		if !weatherOK.Load() {
			w.WriteHeader(http.StatusServiceUnavailable)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"current":{"time":"2026-12-30T07:30","temperature_2m":31.1,"relative_humidity_2m":71,"precipitation":0,"weather_code":1,"wind_speed_10m":14.5,"surface_pressure":1010.2,"cloud_cover":25}}`))
	}))
	defer wSrv.Close()

	mSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotMarineQuery.Store(r.URL.Query())
		base := time.Date(time.Now().UTC().Year(), time.Now().UTC().Month(), time.Now().UTC().Day(), 0, 0, 0, 0, time.UTC)
		times := []string{}
		levels := []string{}
		curve := []float64{-0.3, 0.1, 0.5, 0.9, 1.2, 1.3, 1.2, 0.9, 0.5, 0.1, -0.2, -0.4, -0.3, 0.0, 0.4, 0.8, 1.1, 1.2, 1.0, 0.7, 0.3, 0.0, -0.2, -0.3}
		for i, v := range curve {
			times = append(times, fmt.Sprintf("%q", base.Add(time.Duration(i)*time.Hour).Format("2006-01-02T15:04")))
			levels = append(levels, fmt.Sprintf("%.2f", v))
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = fmt.Fprintf(w, `{"current":{"time":"2026-12-30T07:30","sea_level_height_msl":0.85,"wave_height":0.5,"sea_surface_temperature":28.9},"hourly":{"time":[%s],"sea_level_height_msl":[%s]}}`, strings.Join(times, ","), strings.Join(levels, ","))
	}))
	defer mSrv.Close()

	t.Setenv("OPEN_METEO_WEATHER_URL", wSrv.URL)
	t.Setenv("OPEN_METEO_MARINE_URL", mSrv.URL)
	t.Setenv("OPEN_METEO_API_KEY", "test-openmeteo-key")

	f := newFixture(t)
	w := f.newWork()
	other := f.register(models.RoleManager, "outsider-manager")

	basePath := "/api/v1/projects/" + w.projectID
	condRes := f.must(http.MethodGet, basePath+"/conditions?plotId="+w.plotID, w.manager.token, nil, http.StatusOK)
	if condRes.str("plotId") != w.plotID {
		t.Fatalf("expected plotId %s, got %q", w.plotID, condRes.str("plotId"))
	}
	if got := condRes.body["weather"].(map[string]any)["temperatureC"]; got != 31.1 {
		t.Fatalf("expected live 31.1 C from upstream, got %v", got)
	}
	if got := condRes.body["tide"].(map[string]any)["seaLevelHeightM"]; got != 0.85 {
		t.Fatalf("expected live sea level 0.85 m, got %v", got)
	}
	if condRes.str("tideSummary") == "" || condRes.str("weatherSummary") == "" {
		t.Fatalf("expected autopopulated summaries, got %s", condRes.raw)
	}
	if strings.Contains(strings.ToLower(string(condRes.raw)), "sandbox") {
		t.Fatalf("live conditions response must not mention sandbox: %s", condRes.raw)
	}
	wq := gotWeatherQuery.Load().(url.Values)
	mq := gotMarineQuery.Load().(url.Values)
	if wq.Get("latitude") != "-4.05320" || mq.Get("longitude") != "39.67410" {
		t.Fatalf("expected plot coordinates sent upstream, got weather=%v marine=%v", wq, mq)
	}
	if wq.Get("apikey") != "test-openmeteo-key" || mq.Get("apikey") != "test-openmeteo-key" {
		t.Fatal("expected optional OPEN_METEO_API_KEY forwarded to upstream")
	}

	// Explicit GPS coordinates path (monitor field position).
	condGPS := f.must(http.MethodGet, basePath+"/conditions?lat=-3.9&lon=39.6", w.manager.token, nil, http.StatusOK)
	if condGPS.str("plotId") != "" {
		t.Fatalf("GPS query should not bind a plotId, got %q", condGPS.str("plotId"))
	}

	// Weather endpoint returns live upstream data, not 27.4.
	weatherRes := f.must(http.MethodGet, basePath+"/weather?plotId="+w.plotID, w.manager.token, nil, http.StatusOK)
	if weatherRes.str("source") != "open-meteo" || weatherRes.body["temperatureC"] != 31.1 {
		t.Fatalf("weather handler must proxy live data, got %s", weatherRes.raw)
	}

	// Salinity never invents 34.2 ppt.
	salRes := f.must(http.MethodGet, basePath+"/salinity", w.manager.token, nil, http.StatusOK)
	salBody, err := json.Marshal(salRes.body)
	if err != nil || strings.Contains(string(salBody), "34.2") || salRes.body["salinityPpt"] != nil {
		t.Fatalf("salinity must be null/unavailable without a real feed, got %s", salRes.raw)
	}

	// Outsider manager cannot read another project's conditions.
	outsiderRes := f.call(http.MethodGet, basePath+"/conditions", other.token, nil)
	if outsiderRes.status != http.StatusForbidden {
		t.Fatalf("expected 403 for outsider manager, got %d (%s)", outsiderRes.status, outsiderRes.raw)
	}

	// Unknown plotId rejected with validation error, not silently geocoded elsewhere.
	badPlot := f.call(http.MethodGet, basePath+"/conditions?plotId="+uuid.NewString(), w.manager.token, nil)
	if badPlot.status != http.StatusUnprocessableEntity {
		t.Fatalf("expected 422 for unknown plotId, got %d (%s)", badPlot.status, badPlot.raw)
	}

	// Upstream weather outage: conditions degrade partially (tide survives) and /weather fails closed 502.
	// Use uncached GPS coordinates so the earlier 10-minute cache entry is not reused.
	weatherOK.Store(false)
	partial := f.must(http.MethodGet, basePath+"/conditions?lat=-3.8123&lon=39.7123", w.manager.token, nil, http.StatusOK)
	if partial.body["weather"] != nil || partial.body["tide"] == nil {
		t.Fatalf("expected weather nil and tide present during outage, got %s", partial.raw)
	}
	weatherDown := f.call(http.MethodGet, basePath+"/weather?lat=-3.8123&lon=39.7123", w.manager.token, nil)
	if weatherDown.status != http.StatusBadGateway {
		t.Fatalf("expected 502 from /weather when upstream down, got %d", weatherDown.status)
	}
}
