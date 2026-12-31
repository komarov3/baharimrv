package api

import (
	"errors"
	"net/http"

	"github.com/baharilink/baharimrv/internal/httpx"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/baharilink/baharimrv/internal/verification"
	"github.com/gin-gonic/gin"
	"github.com/google/uuid"
)

// resolutionRequest is the body both resolution routes accept. The password is the same
// step-up confirmation the alerts and export routes require: closing someone else's
// dispute overrides a field record, so it is not a routine click.
type resolutionRequest struct {
	Password   string `json:"password"`
	Outcome    string `json:"outcome"`
	Resolution string `json:"resolution"`
}

func (r *router) adminResolveDispute(c *gin.Context) {
	var body resolutionRequest
	if !httpx.BindJSON(c, &body) {
		return
	}
	if !r.auth.CheckPassword(c.GetString("user_id"), body.Password) {
		httpx.Error(c, http.StatusForbidden, "step_up_failed", "Recent password confirmation is required.")
		return
	}
	id, ok := pathUUID(c)
	if !ok {
		return
	}
	dispute, err := r.verification.ResolveDispute(c.Request.Context(), id, c.GetString("user_id"), body.Outcome, body.Resolution)
	if err != nil {
		failResolution(c, err)
		return
	}
	c.JSON(http.StatusOK, dispute)
}

func (r *router) adminResolveCorrection(c *gin.Context) {
	var body resolutionRequest
	if !httpx.BindJSON(c, &body) {
		return
	}
	if !r.auth.CheckPassword(c.GetString("user_id"), body.Password) {
		httpx.Error(c, http.StatusForbidden, "step_up_failed", "Recent password confirmation is required.")
		return
	}
	id, ok := pathUUID(c)
	if !ok {
		return
	}
	correction, err := r.verification.ResolveCorrection(c.Request.Context(), id, c.GetString("user_id"), body.Outcome, body.Resolution)
	if err != nil {
		failResolution(c, err)
		return
	}
	c.JSON(http.StatusOK, correction)
}

// adminDisputeRows joins the names an operator actually scans for; the bare rows carry
// only uuids, which is why the queue was unreadable in the console.
type adminDisputeRow struct {
	models.Dispute
	ActivityTitle string `json:"activityTitle"`
	ProjectName   string `json:"projectName"`
}

type adminCorrectionRow struct {
	models.Correction
	ActivityTitle string `json:"activityTitle"`
	ProjectName   string `json:"projectName"`
	VerifierName  string `json:"verifierName"`
}

func (r *router) adminDisputes(c *gin.Context) {
	var items []adminDisputeRow
	if err := r.db.Table("disputes d").
		Select(`d.*, a.title AS activity_title, p.name AS project_name`).
		Joins("LEFT JOIN conservation_activities a ON a.id = d.activity_id").
		Joins("LEFT JOIN conservation_projects p ON p.id = a.project_id").
		Order("d.created_at desc").Limit(200).Scan(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminCorrections(c *gin.Context) {
	var items []adminCorrectionRow
	if err := r.db.Table("corrections cr").
		Select(`cr.*, a.title AS activity_title, p.name AS project_name, u.display_name AS verifier_name`).
		Joins("LEFT JOIN conservation_activities a ON a.id = cr.activity_id").
		Joins("LEFT JOIN conservation_projects p ON p.id = a.project_id").
		Joins("LEFT JOIN users u ON u.id = cr.requested_by").
		Order("cr.created_at desc").Limit(200).Scan(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func pathUUID(c *gin.Context) (string, bool) {
	id, err := uuid.Parse(c.Param("id"))
	if err != nil {
		httpx.Error(c, http.StatusNotFound, "not_found", "No such record.")
		return "", false
	}
	return id.String(), true
}

// failResolution maps the two lifecycle sentinels; everything else, domain errors
// included, already has a status mapping in fail().
func failResolution(c *gin.Context, err error) {
	switch {
	case errors.Is(err, verification.ErrNotFound):
		httpx.Error(c, http.StatusNotFound, "not_found", "No such record.")
	case errors.Is(err, verification.ErrClosed):
		httpx.Error(c, http.StatusConflict, "already_resolved", "This record has already been resolved.")
	default:
		fail(c, err)
	}
}
