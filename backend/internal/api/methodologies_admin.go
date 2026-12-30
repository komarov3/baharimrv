package api

import (
	"bytes"
	"encoding/json"
	"errors"
	"net/http"
	"strings"
	"time"

	"github.com/baharilink/baharimrv/internal/domain"
	"github.com/baharilink/baharimrv/internal/httpx"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/baharilink/baharimrv/internal/mrv"
	"github.com/gin-gonic/gin"
	"github.com/google/uuid"
	"gorm.io/datatypes"
	"gorm.io/gorm"
)

type methodologyWriteRequest struct {
	Code             string          `json:"code"`
	Name             string          `json:"name"`
	Version          string          `json:"version"`
	RequiredEvidence string          `json:"requiredEvidence"`
	Estimation       json.RawMessage `json:"estimation"`
}

func validateMethodologyEstimation(raw json.RawMessage) (datatypes.JSON, error) {
	trimmed := bytes.TrimSpace(raw)
	if len(trimmed) == 0 || string(trimmed) == "null" {
		return datatypes.JSON(`{}`), nil
	}
	var obj map[string]any
	if err := json.Unmarshal(trimmed, &obj); err != nil || obj == nil {
		return nil, domain.Invalid("estimation must be a JSON object")
	}
	var params mrv.EstimationParams
	if err := json.Unmarshal(trimmed, &params); err != nil {
		return nil, domain.Invalid("estimation parameters are invalid: %v", err)
	}
	return datatypes.JSON(trimmed), nil
}

func (r *router) createMethodologyAdmin(c *gin.Context) {
	var body methodologyWriteRequest
	if !httpx.BindJSON(c, &body) {
		return
	}
	body.Code = strings.ToUpper(strings.TrimSpace(body.Code))
	body.Name = strings.TrimSpace(body.Name)
	body.Version = strings.TrimSpace(body.Version)
	body.RequiredEvidence = strings.TrimSpace(body.RequiredEvidence)
	if body.Code == "" || len(body.Code) > 80 {
		httpx.Error(c, http.StatusUnprocessableEntity, "invalid_methodology", "A methodology code of up to 80 characters is required.")
		return
	}
	if body.Name == "" || body.Version == "" || body.RequiredEvidence == "" {
		httpx.Error(c, http.StatusUnprocessableEntity, "invalid_methodology", "Name, version and requiredEvidence are required.")
		return
	}
	est, err := validateMethodologyEstimation(body.Estimation)
	if err != nil {
		fail(c, err)
		return
	}
	now := time.Now().UTC()
	item := models.Methodology{
		ID: uuid.NewString(), Code: body.Code, Name: body.Name, Version: body.Version,
		RequiredEvidence: body.RequiredEvidence, Estimation: est, CreatedAt: now, UpdatedAt: now,
	}
	if err := r.db.Create(&item).Error; err != nil {
		if errors.Is(err, gorm.ErrDuplicatedKey) {
			httpx.Error(c, http.StatusConflict, "methodology_exists", "A methodology with this code already exists.")
			return
		}
		fail(c, err)
		return
	}
	c.JSON(http.StatusCreated, item)
}

func (r *router) updateMethodologyAdmin(c *gin.Context) {
	var item models.Methodology
	if err := r.db.Where("id = ?", c.Param("id")).First(&item).Error; err != nil {
		fail(c, err)
		return
	}
	var body methodologyWriteRequest
	if !httpx.BindJSON(c, &body) {
		return
	}
	if strings.TrimSpace(body.Name) != "" {
		item.Name = strings.TrimSpace(body.Name)
	}
	if strings.TrimSpace(body.Version) != "" {
		item.Version = strings.TrimSpace(body.Version)
	}
	if strings.TrimSpace(body.RequiredEvidence) != "" {
		item.RequiredEvidence = strings.TrimSpace(body.RequiredEvidence)
	}
	if len(bytes.TrimSpace(body.Estimation)) > 0 && string(bytes.TrimSpace(body.Estimation)) != "null" {
		est, err := validateMethodologyEstimation(body.Estimation)
		if err != nil {
			fail(c, err)
			return
		}
		item.Estimation = est
	}
	item.UpdatedAt = time.Now().UTC()
	if err := r.db.Model(&item).Updates(map[string]any{
		"name": item.Name, "version": item.Version, "required_evidence": item.RequiredEvidence,
		"estimation": item.Estimation, "updated_at": item.UpdatedAt,
	}).Error; err != nil {
		fail(c, err)
		return
	}
	r.db.Where("id = ?", item.ID).First(&item)
	c.JSON(http.StatusOK, item)
}
