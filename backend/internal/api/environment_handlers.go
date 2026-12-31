package api

import (
	"context"
	"errors"
	"math"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/baharilink/baharimrv/internal/domain"
	"github.com/baharilink/baharimrv/internal/environment"
	"github.com/baharilink/baharimrv/internal/httpx"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/gin-gonic/gin"
	"gorm.io/gorm"
)

func (r *router) resolveProjectCoords(c *gin.Context) (float64, float64, string, error) {
	ctx := c.Request.Context()
	plotID := strings.TrimSpace(c.Query("plotId"))
	if plotID != "" {
		var plot models.Plot
		if err := r.db.WithContext(ctx).Where("id = ? AND project_id = ?", plotID, c.Param("id")).First(&plot).Error; err != nil {
			if errors.Is(err, gorm.ErrRecordNotFound) {
				return 0, 0, "", domain.Invalid("the selected plot does not belong to this project")
			}
			return 0, 0, "", err
		}
		return plot.Latitude, plot.Longitude, plot.ID, nil
	}
	rawLat, rawLon := strings.TrimSpace(c.Query("lat")), strings.TrimSpace(c.Query("lon"))
	if rawLat != "" || rawLon != "" {
		if rawLat == "" || rawLon == "" {
			return 0, 0, "", domain.Invalid("both lat and lon are required when supplying coordinates")
		}
		lat, err1 := strconv.ParseFloat(rawLat, 64)
		lon, err2 := strconv.ParseFloat(rawLon, 64)
		if err1 != nil || err2 != nil || math.IsNaN(lat) || math.IsNaN(lon) || lat < -90 || lat > 90 || lon < -180 || lon > 180 {
			return 0, 0, "", domain.Invalid("coordinates must be valid WGS84 decimal degrees")
		}
		return lat, lon, "", nil
	}
	var plots []models.Plot
	if err := r.db.WithContext(ctx).Where("project_id = ?", c.Param("id")).Find(&plots).Error; err != nil {
		return 0, 0, "", err
	}
	if len(plots) == 0 {
		return 0, 0, "", domain.Invalid("the project has no plots yet; select a plot or provide coordinates")
	}
	sumLat, sumLon := 0.0, 0.0
	for _, p := range plots {
		sumLat += p.Latitude
		sumLon += p.Longitude
	}
	n := float64(len(plots))
	return sumLat / n, sumLon / n, "", nil
}

func (r *router) fetchConditions(ctx context.Context, lat, lon float64, plotID string) (environment.Conditions, error) {
	ctx, cancel := context.WithTimeout(ctx, 14*time.Second)
	defer cancel()
	return r.environment.Fetch(ctx, lat, lon, plotID)
}

func (r *router) projectConditions(c *gin.Context) {
	if err := r.projects.AssertProjectAccess(c.GetString("user_id"), c.Param("id")); err != nil {
		fail(c, err)
		return
	}
	lat, lon, plotID, err := r.resolveProjectCoords(c)
	if err != nil {
		fail(c, err)
		return
	}
	cond, err := r.fetchConditions(c.Request.Context(), lat, lon, plotID)
	if err != nil {
		httpx.Error(c, http.StatusBadGateway, "environment_unavailable", "Live weather and tide services are unreachable right now. Enter conditions manually or retry shortly.")
		return
	}
	c.JSON(http.StatusOK, cond)
}

func (r *router) projectWeather(c *gin.Context) {
	if err := r.projects.AssertProjectAccess(c.GetString("user_id"), c.Param("id")); err != nil {
		fail(c, err)
		return
	}
	lat, lon, plotID, err := r.resolveProjectCoords(c)
	if err != nil {
		fail(c, err)
		return
	}
	cond, err := r.fetchConditions(c.Request.Context(), lat, lon, plotID)
	if err != nil || cond.Weather == nil {
		httpx.Error(c, http.StatusBadGateway, "weather_unavailable", "Live weather data is unavailable right now. Enter weather manually or retry.")
		return
	}
	w := cond.Weather
	c.JSON(http.StatusOK, gin.H{
		"source": w.Source, "temperatureC": w.TemperatureC, "humidityPct": w.HumidityPct,
		"windKph": w.WindKph, "precipitationMm": w.PrecipitationMm, "weatherCode": w.WeatherCode,
		"weatherText": w.WeatherText, "cloudCoverPct": w.CloudCoverPct, "pressureHpa": w.PressureHpa,
		"observedAt": w.ObservedAt, "weatherSummary": cond.WeatherSummary, "attribution": cond.Attribution,
		"note": "Live Open-Meteo weather model conditions (modelled estimate, not a field instrument reading).",
	})
}

func (r *router) projectSalinity(c *gin.Context) {
	if err := r.projects.AssertProjectAccess(c.GetString("user_id"), c.Param("id")); err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{
		"source":      "unavailable",
		"salinityPpt": nil,
		"note":        "No verified live nearshore salinity feed is configured. Record salinity with a calibrated field meter or laboratory sample.",
	})
}
