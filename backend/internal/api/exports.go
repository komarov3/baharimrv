package api

import (
	"encoding/json"
	"errors"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/baharilink/baharimrv/internal/exports"
	"github.com/baharilink/baharimrv/internal/httpx"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/gin-gonic/gin"
	"github.com/google/uuid"
	"gorm.io/datatypes"
)

// adminExportKinds lets the console offer the supported kinds instead of letting an
// operator type a string that the worker rejects after the job is already queued.
func (r *router) adminExportKinds(c *gin.Context) {
	c.JSON(http.StatusOK, gin.H{"items": exports.Kinds()})
}

// adminCreateExport queues a job. Rendering happens in the export loop, not here, so a
// large projection cannot hold a request open past the gateway timeout.
func (r *router) adminCreateExport(c *gin.Context) {
	var body struct {
		Password string         `json:"password"`
		Kind     string         `json:"kind"`
		Filters  map[string]any `json:"filters"`
	}
	if !httpx.BindJSON(c, &body) {
		return
	}
	if !exports.IsKnownKind(body.Kind) {
		httpx.Error(c, http.StatusUnprocessableEntity, "unknown_export_kind",
			"Supported kinds: "+strings.Join(exports.Kinds(), ", "))
		return
	}
	// Only these keys survive into the stored blob; the worker reads a typed struct, so
	// an unexpected key can never reach a statement.
	scoped := map[string]string{}
	for _, key := range []string{"projectId", "from", "to"} {
		if value, ok := body.Filters[key].(string); ok && value != "" {
			scoped[key] = value
		}
	}
	raw, err := json.Marshal(scoped)
	if err != nil {
		fail(c, err)
		return
	}
	if !r.auth.CheckPassword(c.GetString("user_id"), body.Password) {
		httpx.Error(c, http.StatusForbidden, "step_up_failed", "Recent password confirmation is required.")
		return
	}
	job := models.ExportJob{
		ID: uuid.NewString(), Requester: c.GetString("user_id"), Kind: body.Kind,
		Filters: datatypes.JSON(raw), Status: "requested", CreatedAt: time.Now().UTC(),
	}
	if err := r.db.Create(&job).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusCreated, job)
}

func (r *router) adminListExports(c *gin.Context) {
	var items []models.ExportJob
	if err := r.db.Order("created_at desc").Limit(200).Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items, "kinds": exports.Kinds()})
}

// adminDownloadExport streams a rendered artefact. The artefact is addressed by job id
// only; the stored file reference is never taken from the request and is re-checked
// against the exports root inside the service.
func (r *router) adminDownloadExport(c *gin.Context) {
	if r.exports == nil {
		httpx.Error(c, http.StatusServiceUnavailable, "exports_unavailable", "The export worker is not configured.")
		return
	}
	id, err := uuid.Parse(c.Param("id"))
	if err != nil {
		httpx.Error(c, http.StatusNotFound, "export_not_found", "No such export job.")
		return
	}
	path, filename, rows, err := r.exports.Artifact(id.String())
	if err != nil {
		if errors.Is(err, exports.ErrNotReady) {
			httpx.Error(c, http.StatusConflict, "export_not_ready",
				"This export has not been rendered, or its download window has closed.")
			return
		}
		httpx.Error(c, http.StatusNotFound, "export_not_found", err.Error())
		return
	}
	c.Header("Content-Disposition", `attachment; filename="`+filename+`"`)
	c.Header("X-Export-Rows", strconv.Itoa(rows))
	c.Header("Cache-Control", "private, no-store")
	c.File(path)
}
