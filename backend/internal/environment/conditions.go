// Package environment fetches live weather and marine conditions from Open-Meteo
// (weather forecast models and Copernicus Marine / ECMWF / GFS wave+tide models).
// It never substitutes synthetic or hardcoded values when an upstream is down:
// missing components come back nil with an explanatory note in Notes.
package environment

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"net/http"
	"net/url"
	"os"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

const Attribution = "Open-Meteo (ECMWF / Copernicus Marine / GFS models)"

type Weather struct {
	TemperatureC    *float64 `json:"temperatureC"`
	HumidityPct     *int     `json:"humidityPct"`
	WindKph         *float64 `json:"windKph"`
	PrecipitationMm *float64 `json:"precipitationMm"`
	WeatherCode     *int     `json:"weatherCode"`
	WeatherText     string   `json:"weatherText"`
	CloudCoverPct   *int     `json:"cloudCoverPct"`
	PressureHpa     *float64 `json:"pressureHpa"`
	ObservedAt      string   `json:"observedAt,omitempty"`
	Source          string   `json:"source"`
}

type Tide struct {
	SeaLevelHeightM *float64 `json:"seaLevelHeightM"`
	WaveHeightM     *float64 `json:"waveHeightM"`
	SeaSurfaceTempC *float64 `json:"seaSurfaceTempC"`
	State           string   `json:"state,omitempty"`
	Trend           string   `json:"trend,omitempty"`
	TurnLabel       string   `json:"turnLabel,omitempty"`
	MinutesToTurn   *int     `json:"minutesToTurn,omitempty"`
	ObservedAt      string   `json:"observedAt,omitempty"`
	Source          string   `json:"source"`
}

type Conditions struct {
	Latitude       float64  `json:"latitude"`
	Longitude      float64  `json:"longitude"`
	PlotID         string   `json:"plotId,omitempty"`
	FetchedAt      string   `json:"fetchedAt"`
	Weather        *Weather `json:"weather"`
	Tide           *Tide    `json:"tide"`
	WeatherSummary string   `json:"weatherSummary"`
	TideSummary    string   `json:"tideSummary"`
	Attribution    string   `json:"attribution"`
	Notes          []string `json:"notes"`
}

type Options struct {
	WeatherBaseURL string
	MarineBaseURL  string
	APIKey         string
	HTTPClient     *http.Client
	Now            func() time.Time
	CacheTTL       time.Duration
}

type cacheEntry struct {
	conditions Conditions
	expiresAt  time.Time
}

type Service struct {
	weatherBaseURL string
	marineBaseURL  string
	apiKey         string
	client         *http.Client
	now            func() time.Time
	cacheTTL       time.Duration

	mu    sync.Mutex
	cache map[string]cacheEntry
}

func NewService(opts Options) *Service {
	if strings.TrimSpace(opts.WeatherBaseURL) == "" {
		opts.WeatherBaseURL = "https://api.open-meteo.com/v1/forecast"
	}
	if strings.TrimSpace(opts.MarineBaseURL) == "" {
		opts.MarineBaseURL = "https://marine-api.open-meteo.com/v1/marine"
	}
	if opts.HTTPClient == nil {
		opts.HTTPClient = &http.Client{Timeout: 10 * time.Second}
	}
	if opts.Now == nil {
		opts.Now = time.Now
	}
	if opts.CacheTTL <= 0 {
		opts.CacheTTL = 10 * time.Minute
	}
	return &Service{
		weatherBaseURL: strings.TrimRight(opts.WeatherBaseURL, "/"),
		marineBaseURL:  strings.TrimRight(opts.MarineBaseURL, "/"),
		apiKey:         opts.APIKey,
		client:         opts.HTTPClient,
		now:            opts.Now,
		cacheTTL:       opts.CacheTTL,
		cache:          make(map[string]cacheEntry),
	}
}

func NewServiceFromEnv() *Service {
	return NewService(Options{
		WeatherBaseURL: os.Getenv("OPEN_METEO_WEATHER_URL"),
		MarineBaseURL:  os.Getenv("OPEN_METEO_MARINE_URL"),
		APIKey:         os.Getenv("OPEN_METEO_API_KEY"),
	})
}

func (s *Service) Fetch(ctx context.Context, lat, lon float64, plotID string) (Conditions, error) {
	if math.IsNaN(lat) || math.IsNaN(lon) || lat < -90 || lat > 90 || lon < -180 || lon > 180 {
		return Conditions{}, errors.New("coordinates are outside valid WGS84 bounds")
	}
	key := fmt.Sprintf("%.3f,%.3f", lat, lon)
	s.mu.Lock()
	if entry, ok := s.cache[key]; ok && s.now().Before(entry.expiresAt) {
		cond := entry.conditions
		cond.PlotID = plotID
		s.mu.Unlock()
		return cond, nil
	}
	s.mu.Unlock()

	type result struct {
		kind string
		w    *Weather
		t    *Tide
		err  error
	}
	results := make(chan result, 2)
	go func() {
		w, err := s.fetchWeather(ctx, lat, lon)
		results <- result{kind: "weather", w: w, err: err}
	}()
	go func() {
		t, err := s.fetchTide(ctx, lat, lon)
		results <- result{kind: "tide", t: t, err: err}
	}()

	cond := Conditions{
		Latitude: lat, Longitude: lon, PlotID: plotID,
		FetchedAt:   s.now().UTC().Format(time.RFC3339),
		Attribution: Attribution, Notes: []string{},
	}
	var wErr, tErr error
	for i := 0; i < 2; i++ {
		r := <-results
		if r.kind == "weather" {
			cond.Weather, wErr = r.w, r.err
		} else {
			cond.Tide, tErr = r.t, r.err
		}
	}
	if wErr != nil {
		cond.Notes = append(cond.Notes, "Live weather is temporarily unavailable; enter weather manually.")
	}
	if tErr != nil {
		cond.Notes = append(cond.Notes, "Live tide and sea-level data is temporarily unavailable; enter tide manually.")
	}
	if cond.Weather != nil {
		cond.WeatherSummary = FormatWeatherSummary(*cond.Weather)
	}
	if cond.Tide != nil {
		cond.TideSummary = FormatTideSummary(*cond.Tide)
	}
	if cond.Tide != nil {
		cond.Notes = append(cond.Notes, "Sea level is modelled relative to mean sea level (MSL), not local chart datum; coastal accuracy is limited (~8 km model grid).")
	}

	if wErr != nil && tErr != nil {
		return cond, fmt.Errorf("both weather and marine providers failed: %v; %v", wErr, tErr)
	}

	s.mu.Lock()
	s.cache[key] = cacheEntry{conditions: cond, expiresAt: s.now().Add(s.cacheTTL)}
	s.mu.Unlock()
	return cond, nil
}

func (s *Service) getJSON(ctx context.Context, rawURL string, target any) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return err
	}
	resp, err := s.client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	if err != nil {
		return err
	}
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("upstream returned HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(body))[:minInt(len(body), 200)])
	}
	if err := json.Unmarshal(body, target); err != nil {
		return err
	}
	return nil
}

func (s *Service) withAPIKey(values url.Values) {
	if s.apiKey != "" {
		values.Set("apikey", s.apiKey)
	}
}

func (s *Service) fetchWeather(ctx context.Context, lat, lon float64) (*Weather, error) {
	q := url.Values{}
	q.Set("latitude", strconv.FormatFloat(lat, 'f', 5, 64))
	q.Set("longitude", strconv.FormatFloat(lon, 'f', 5, 64))
	q.Set("current", "temperature_2m,relative_humidity_2m,precipitation,weather_code,wind_speed_10m,surface_pressure,cloud_cover")
	q.Set("wind_speed_unit", "kmh")
	q.Set("timezone", "GMT")
	s.withAPIKey(q)
	var payload struct {
		Error   bool   `json:"error"`
		Reason  string `json:"reason"`
		Current struct {
			Time          string   `json:"time"`
			Temperature   *float64 `json:"temperature_2m"`
			Humidity      *float64 `json:"relative_humidity_2m"`
			Precipitation *float64 `json:"precipitation"`
			WeatherCode   *int     `json:"weather_code"`
			WindSpeed     *float64 `json:"wind_speed_10m"`
			Pressure      *float64 `json:"surface_pressure"`
			CloudCover    *float64 `json:"cloud_cover"`
		} `json:"current"`
	}
	if err := s.getJSON(ctx, s.weatherBaseURL+"?"+q.Encode(), &payload); err != nil {
		return nil, err
	}
	if payload.Error || payload.Current.Time == "" {
		return nil, fmt.Errorf("weather payload rejected: %s", payload.Reason)
	}
	w := &Weather{
		TemperatureC:    payload.Current.Temperature,
		WindKph:         round1Ptr(payload.Current.WindSpeed),
		PrecipitationMm: payload.Current.Precipitation,
		WeatherCode:     payload.Current.WeatherCode,
		ObservedAt:      payload.Current.Time + "Z",
		Source:          "open-meteo",
	}
	if payload.Current.Humidity != nil {
		h := int(math.Round(*payload.Current.Humidity))
		w.HumidityPct = &h
	}
	if payload.Current.CloudCover != nil {
		cc := int(math.Round(*payload.Current.CloudCover))
		w.CloudCoverPct = &cc
	}
	w.PressureHpa = round1Ptr(payload.Current.Pressure)
	if payload.Current.WeatherCode != nil {
		w.WeatherText = WMOWeatherText(*payload.Current.WeatherCode)
	}
	return w, nil
}

func (s *Service) fetchTide(ctx context.Context, lat, lon float64) (*Tide, error) {
	q := url.Values{}
	q.Set("latitude", strconv.FormatFloat(lat, 'f', 5, 64))
	q.Set("longitude", strconv.FormatFloat(lon, 'f', 5, 64))
	q.Set("current", "sea_level_height_msl,wave_height,sea_surface_temperature")
	q.Set("hourly", "sea_level_height_msl")
	q.Set("forecast_days", "2")
	q.Set("timezone", "GMT")
	s.withAPIKey(q)
	var payload struct {
		Error   bool   `json:"error"`
		Reason  string `json:"reason"`
		Current struct {
			Time           string   `json:"time"`
			SeaLevel       *float64 `json:"sea_level_height_msl"`
			WaveHeight     *float64 `json:"wave_height"`
			SeaSurfaceTemp *float64 `json:"sea_surface_temperature"`
		} `json:"current"`
		Hourly struct {
			Time     []string   `json:"time"`
			SeaLevel []*float64 `json:"sea_level_height_msl"`
		} `json:"hourly"`
	}
	if err := s.getJSON(ctx, s.marineBaseURL+"?"+q.Encode(), &payload); err != nil {
		return nil, err
	}
	if payload.Error || payload.Current.Time == "" {
		return nil, fmt.Errorf("marine payload rejected: %s", payload.Reason)
	}
	t := &Tide{
		SeaLevelHeightM: payload.Current.SeaLevel,
		WaveHeightM:     round2Ptr(payload.Current.WaveHeight),
		SeaSurfaceTempC: round1Ptr(payload.Current.SeaSurfaceTemp),
		ObservedAt:      payload.Current.Time + "Z",
		Source:          "open-meteo",
	}
	if t.SeaLevelHeightM != nil {
		t.State, t.Trend, t.TurnLabel, t.MinutesToTurn = DeriveTideState(*t.SeaLevelHeightM, payload.Hourly.Time, payload.Hourly.SeaLevel, s.now().UTC())
	}
	return t, nil
}

// DeriveTideState classifies the tidal state from hourly model sea levels.
// Heights are above mean sea level; the level 0.0 m itself is NOT used to mean
// "low tide" because mean sea level sits between high and low water.
func DeriveTideState(currentLevel float64, times []string, levels []*float64, now time.Time) (state, trend, turnLabel string, minutesToTurn *int) {
	type sample struct {
		t time.Time
		v float64
	}
	samples := make([]sample, 0, len(times))
	for i, raw := range times {
		if i >= len(levels) || levels[i] == nil {
			continue
		}
		parsed, err := time.Parse("2006-01-02T15:04", raw)
		if err != nil {
			continue
		}
		parsed = parsed.UTC()
		if parsed.Before(now.Add(-2*time.Hour)) || parsed.After(now.Add(20*time.Hour)) {
			continue
		}
		samples = append(samples, sample{t: parsed, v: *levels[i]})
	}
	if len(samples) < 4 {
		return "", "", "", nil
	}
	sort.Slice(samples, func(i, j int) bool { return samples[i].t.Before(samples[j].t) })

	interpolate := func(at time.Time) (float64, bool) {
		for i := 0; i+1 < len(samples); i++ {
			a, b := samples[i], samples[i+1]
			if (at.Equal(a.t) || at.After(a.t)) && at.Before(b.t) {
				span := b.t.Sub(a.t).Seconds()
				if span <= 0 {
					return a.v, true
				}
				ratio := at.Sub(a.t).Seconds() / span
				return a.v + (b.v-a.v)*ratio, true
			}
		}
		if at.Equal(samples[len(samples)-1].t) {
			return samples[len(samples)-1].v, true
		}
		return 0, false
	}

	// Find the next extremum (local max or min) after now.
	for i := 1; i+1 < len(samples); i++ {
		if !samples[i].t.After(now) {
			continue
		}
		prev, cur, next := samples[i-1].v, samples[i].v, samples[i+1].v
		isMax := cur >= prev && cur > next && cur-prev > 1e-4
		isMin := cur <= prev && cur < next && prev-cur > 1e-4
		if !isMax && !isMin {
			continue
		}
		mins := int(math.Round(samples[i].t.Sub(now).Minutes()))
		if mins < 0 {
			return "", "", "", nil
		}
		if isMax {
			turnLabel = "high water"
			if mins <= 45 {
				return "High tide (slack)", "slack", turnLabel, &mins
			}
			return "Rising tide (flood)", "rising", turnLabel, &mins
		}
		turnLabel = "low water"
		if mins <= 45 {
			return "Low tide (slack)", "slack", turnLabel, &mins
		}
		return "Falling tide (ebb)", "falling", turnLabel, &mins
	}

	prevL, okPrev := interpolate(now.Add(-time.Hour))
	nextL, okNext := interpolate(now.Add(time.Hour))
	if !okPrev || !okNext {
		return "", "", "", nil
	}
	switch diff := nextL - prevL; {
	case diff > 0.03:
		return "Rising tide (flood)", "rising", "", nil
	case diff < -0.03:
		return "Falling tide (ebb)", "falling", "", nil
	default:
		return "Slack water", "slack", "", nil
	}
}

func FormatWeatherSummary(w Weather) string {
	parts := []string{}
	if w.WeatherText != "" {
		parts = append(parts, w.WeatherText)
	}
	if w.TemperatureC != nil {
		parts = append(parts, fmt.Sprintf("%.1f°C", *w.TemperatureC))
	}
	if w.HumidityPct != nil {
		parts = append(parts, fmt.Sprintf("%d%% humidity", *w.HumidityPct))
	}
	if w.WindKph != nil {
		parts = append(parts, fmt.Sprintf("wind %.1f km/h", *w.WindKph))
	}
	if w.PrecipitationMm != nil && *w.PrecipitationMm >= 0.05 {
		parts = append(parts, fmt.Sprintf("rain %.1f mm", *w.PrecipitationMm))
	}
	return strings.Join(parts, ", ")
}

func FormatTideSummary(t Tide) string {
	parts := []string{}
	if t.State != "" {
		parts = append(parts, t.State)
	}
	if t.SeaLevelHeightM != nil {
		parts = append(parts, fmt.Sprintf("sea level %+.2f m MSL", *t.SeaLevelHeightM))
	}
	if t.TurnLabel != "" && t.MinutesToTurn != nil {
		parts = append(parts, fmt.Sprintf("%s in %s", t.TurnLabel, humanDuration(*t.MinutesToTurn)))
	}
	if t.WaveHeightM != nil {
		parts = append(parts, fmt.Sprintf("waves %.1f m", *t.WaveHeightM))
	}
	if t.SeaSurfaceTempC != nil {
		parts = append(parts, fmt.Sprintf("water %.1f°C", *t.SeaSurfaceTempC))
	}
	return strings.Join(parts, ", ")
}

func humanDuration(minutes int) string {
	if minutes < 0 {
		minutes = 0
	}
	h, m := minutes/60, minutes%60
	if h == 0 {
		return fmt.Sprintf("%d min", m)
	}
	if m == 0 {
		return fmt.Sprintf("%d h", h)
	}
	return fmt.Sprintf("%d h %d min", h, m)
}

func WMOWeatherText(code int) string {
	switch code {
	case 0:
		return "Clear sky"
	case 1:
		return "Mainly clear"
	case 2:
		return "Partly cloudy"
	case 3:
		return "Overcast"
	case 45, 48:
		return "Foggy"
	case 51:
		return "Light drizzle"
	case 53:
		return "Drizzle"
	case 55:
		return "Dense drizzle"
	case 56, 57:
		return "Freezing drizzle"
	case 61:
		return "Light rain"
	case 63:
		return "Rain"
	case 65:
		return "Heavy rain"
	case 66, 67:
		return "Freezing rain"
	case 71, 73, 75:
		return "Snowfall"
	case 80:
		return "Light rain showers"
	case 81:
		return "Rain showers"
	case 82:
		return "Heavy rain showers"
	case 85, 86:
		return "Snow showers"
	case 95:
		return "Thunderstorm"
	case 96, 99:
		return "Thunderstorm with hail"
	default:
		return "Conditions observed"
	}
}

func round1Ptr(v *float64) *float64 {
	if v == nil {
		return nil
	}
	r := math.Round(*v*10) / 10
	return &r
}

func round2Ptr(v *float64) *float64 {
	if v == nil {
		return nil
	}
	r := math.Round(*v*100) / 100
	return &r
}

func minInt(a, b int) int {
	if a < b {
		return a
	}
	return b
}
