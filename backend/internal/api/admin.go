package api

import (
	"errors"
	"net/http"
	"time"

	"github.com/baharilink/baharimrv/internal/httpx"
	"github.com/baharilink/baharimrv/internal/market"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/baharilink/baharimrv/internal/provenance"
	"github.com/gin-gonic/gin"
	"gorm.io/gorm"
)

func (r *router) adminOverview(c *gin.Context) {
	type counts struct {
		Users              int64 `json:"users"`
		ActiveUsers        int64 `json:"activeUsers"`
		PendingIdentities  int64 `json:"pendingIdentities"`
		FailedIdentities   int64 `json:"failedIdentities"`
		Projects           int64 `json:"projects"`
		Activities         int64 `json:"activities"`
		VerifiedActivities int64 `json:"verifiedActivities"`
		VerificationQueue  int64 `json:"verificationQueue"`
		AnchorsPending     int64 `json:"anchorsPending"`
		AnchorsFailed      int64 `json:"anchorsFailed"`
		Proofs             int64 `json:"proofs"`
		AuditEvents        int64 `json:"auditEvents"`
	}
	var out counts
	r.db.Model(&models.User{}).Count(&out.Users)
	r.db.Model(&models.User{}).Where("status = ?", models.IdentityActive).Count(&out.ActiveUsers)
	r.db.Model(&models.IdentityProvision{}).Where("state IN ?", []string{"pending", "provisioning"}).Count(&out.PendingIdentities)
	r.db.Model(&models.IdentityProvision{}).Where("state = ?", models.IdentityFailed).Count(&out.FailedIdentities)
	r.db.Model(&models.ConservationProject{}).Count(&out.Projects)
	r.db.Model(&models.ConservationActivity{}).Count(&out.Activities)
	r.db.Model(&models.ConservationActivity{}).Where("status = ?", models.ActivityVerified).Count(&out.VerifiedActivities)
	r.db.Model(&models.VerificationRequest{}).Where("status IN ?", []string{"requested", "in_review"}).Count(&out.VerificationQueue)
	r.db.Model(&models.AnchorAttempt{}).Where("status = ?", "pending").Count(&out.AnchorsPending)
	r.db.Model(&models.AnchorAttempt{}).Where("status = ?", "failed").Count(&out.AnchorsFailed)
	r.db.Model(&models.ProofDocument{}).Count(&out.Proofs)
	r.db.Model(&models.AuditEvent{}).Count(&out.AuditEvents)
	c.JSON(http.StatusOK, out)
}

func (r *router) adminUsers(c *gin.Context) {
	var users []models.User
	if err := r.db.Order("created_at desc").Find(&users).Error; err != nil {
		fail(c, err)
		return
	}
	type row struct {
		models.User
		IdentityState string `json:"identityState"`
	}
	out := make([]row, 0, len(users))
	for _, u := range users {
		var ip models.IdentityProvision
		state := "unknown"
		if err := r.db.Where("user_id = ?", u.ID).First(&ip).Error; err == nil {
			state = ip.State
		} else if err != gorm.ErrRecordNotFound {
			fail(c, err)
			return
		}
		out = append(out, row{User: u, IdentityState: state})
	}
	c.JSON(http.StatusOK, gin.H{"items": out})
}

func (r *router) adminIdentities(c *gin.Context) {
	var items []models.IdentityProvision
	if err := r.db.Order("created_at desc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminProjects(c *gin.Context) {
	var items []models.ConservationProject
	if err := r.db.Order("created_at desc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminActivities(c *gin.Context) {
	var items []models.ConservationActivity
	if err := r.db.Order("created_at desc").Limit(500).Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminVerificationRequests(c *gin.Context) {
	var items []models.VerificationRequest
	if err := r.db.Order("created_at desc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

// adminAnchors projects the claim's own status alongside each attempt, because retry is
// decided by the claim and not by the row: an activity can show an early failed attempt
// under a claim that later anchored, and offering "retry" on that row promises a submission
// the provenance service will refuse. The console reads canRetry instead of guessing from
// the attempt status.
func (r *router) adminAnchors(c *gin.Context) {
	type row struct {
		models.AnchorAttempt
		EventStatus string `json:"eventStatus"`
		ActivityID  string `json:"activityId"`
		CanRetry    bool   `json:"canRetry"`
	}
	var items []row
	// Qualified ordering: both tables have created_at, and an unqualified ORDER BY is
	// ambiguous the moment the join exists.
	if err := r.db.Table("anchor_attempts aa").
		Select(`aa.*, pe.status AS event_status, pe.activity_id AS activity_id`).
		Joins("LEFT JOIN provenance_events pe ON pe.id = aa.provenance_event_id").
		Order("aa.created_at desc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	for i := range items {
		items[i].CanRetry = items[i].EventStatus == provenance.StatusPending ||
			items[i].EventStatus == provenance.StatusFailed
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminProofs(c *gin.Context) {
	var items []models.ProofDocument
	if err := r.db.Order("created_at desc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminAuditEvents(c *gin.Context) {
	var items []models.AuditEvent
	if err := r.db.Order("created_at desc").Limit(1000).Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminIntegrations(c *gin.Context) {
	c.JSON(http.StatusOK, gin.H{
		"modes": gin.H{
			"chain":     r.config.ChainMode,
			"satellite": r.config.SatelliteMode,
			"registry":  r.config.RegistryMode,
			"payment":   r.config.PaymentMode,
		},
		"marketAdapters": r.market.AdapterStatuses(),
		"serverTime":     time.Now().UTC(),
	})
}

func (r *router) adminEvidence(c *gin.Context) {
	var items []models.EvidenceObject
	if err := r.db.Order("created_at desc").Limit(1000).Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminDataQuality(c *gin.Context) {
	type out struct {
		Activities        int64 `json:"activities"`
		EvidenceObjects   int64 `json:"evidenceObjects"`
		MonitoringRecords int64 `json:"monitoringRecords"`
	}
	var o out
	r.db.Model(&models.ConservationActivity{}).Count(&o.Activities)
	r.db.Model(&models.EvidenceObject{}).Count(&o.EvidenceObjects)
	r.db.Model(&models.MonitoringRecord{}).Count(&o.MonitoringRecords)
	c.JSON(http.StatusOK, o)
}

func (r *router) adminDisableUser(c *gin.Context) {
	var body struct {
		Password string `json:"password"`
	}
	if !httpx.BindJSON(c, &body) {
		return
	}
	if !r.auth.CheckPassword(c.GetString("user_id"), body.Password) {
		httpx.Error(c, http.StatusForbidden, "step_up_failed", "Recent password confirmation is required.")
		return
	}
	target := c.Param("id")
	if target == c.GetString("user_id") {
		httpx.Error(c, http.StatusConflict, "self_disable",
			"You cannot disable your own account: it would sign you out with no administrator left to re-enable it.")
		return
	}
	if _, err := r.loadTargetUser(c, target); err != nil {
		return
	}
	now := time.Now().UTC()
	if err := r.db.Transaction(func(tx *gorm.DB) error {
		if err := tx.Model(&models.User{}).Where("id = ?", target).
			Update("status", models.UserStatusDisabled).Error; err != nil {
			return err
		}
		return revokeSigninCredentials(tx, target, now)
	}); err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"status": models.UserStatusDisabled})
}

// loadTargetUser turns a bare id into a 404 instead of a silent no-op. Every admin
// mutation here used to be an UPDATE whose WHERE clause could match nothing, so a
// typo'd or deleted id answered 200 and the console reported success.
func (r *router) loadTargetUser(c *gin.Context, target string) (models.User, error) {
	var user models.User
	if err := r.db.First(&user, "id = ?", target).Error; err != nil {
		fail(c, err)
		return user, err
	}
	return user, nil
}

// revokeSigninCredentials ends a user's current access without touching the content
// they authored. An inactive status already blocks validation, but the credential
// rows survive it: re-enabling handed the account back a working session and refresh
// token, so an administrator suspending someone for cause could find them acting as
// themselves again the moment the suspension lifted. After this, re-entry needs the
// password.
func revokeSigninCredentials(tx *gorm.DB, userID string, now time.Time) error {
	for _, table := range []string{"local_sessions", "refresh_grants"} {
		if err := tx.Table(table).Where("user_id = ? AND revoked_at IS NULL", userID).
			Update("revoked_at", now).Error; err != nil {
			return err
		}
	}
	return tx.Table("oauth_grants").Where("user_id = ? AND revoked_at IS NULL", userID).
		Update("revoked_at", now).Error
}

func (r *router) adminEnableUser(c *gin.Context) {
	var body struct {
		Password string `json:"password"`
	}
	if !httpx.BindJSON(c, &body) {
		return
	}
	if !r.auth.CheckPassword(c.GetString("user_id"), body.Password) {
		httpx.Error(c, http.StatusForbidden, "step_up_failed", "Recent password confirmation is required.")
		return
	}
	target := c.Param("id")
	user, err := r.loadTargetUser(c, target)
	if err != nil {
		return
	}
	// A closed account is not a suspension. Its identity fields are already gone and
	// its credentials were destroyed, so re-enabling it would resurrect a row nobody
	// can sign into and pretend the erasure was reversible.
	if user.Status == models.UserStatusClosed || user.ClosedAt != nil {
		httpx.Error(c, http.StatusConflict, "account_closed",
			"This account was closed by its holder and cannot be re-enabled.")
		return
	}
	if err := r.db.Model(&models.User{}).Where("id = ?", target).
		Update("status", models.IdentityActive).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"status": models.IdentityActive})
}

func (r *router) adminRetryAnchor(c *gin.Context) {
	var body struct {
		Password string `json:"password"`
	}
	if !httpx.BindJSON(c, &body) {
		return
	}
	if !r.auth.CheckPassword(c.GetString("user_id"), body.Password) {
		httpx.Error(c, http.StatusForbidden, "step_up_failed", "Recent password confirmation is required.")
		return
	}
	attempt, err := r.loadAnchorAttempt(c, c.Param("id"))
	if err != nil {
		return
	}
	// An anchor_attempts row is the log of a submission that already happened, and nothing
	// polls this table for work: setting a failed attempt back to "pending" promised a
	// submission no worker would ever make and destroyed the record of what had been tried.
	// Retrying goes through the same provenance path the manager-facing route uses, which
	// appends a new attempt for the submission it actually performs.
	var event models.ProvenanceEvent
	if err := r.db.First(&event, "id = ?", attempt.ProvenanceEventID).Error; err != nil {
		fail(c, err)
		return
	}
	// Not projects.RetryAnchor, which is the manager route: that one starts with
	// AssertActivityAccess, and an administrator unsticking a claim whose author is
	// suspended or gone has to be able to reach the queue at all. requireAdmin already ran.
	retried, err := r.anchors.Retry(c.Request.Context(), event.ActivityID)
	if err != nil {
		if errors.Is(err, provenance.ErrNotRetryable) {
			httpx.Error(c, http.StatusConflict, "nothing_to_retry",
				"That claim is already anchored or superseded, so there is no submission to repeat. A commitment already on the ledger is not re-anchored.")
			return
		}
		fail(c, err)
		return
	}
	var attempts int64
	if err := r.db.Model(&models.AnchorAttempt{}).Where("provenance_event_id = ?", retried.ID).Count(&attempts).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{
		"status":               retried.Status,
		"activityId":           retried.ActivityID,
		"eventId":              retried.ID,
		"commitment":           retried.Commitment,
		"transactionReference": retried.TransactionRef,
		"explorerUrl":          r.anchors.ExplorerTransaction(retried),
		"attempts":             attempts,
	})
}

// loadAnchorAttempt exists for the same reason as loadTargetUser: the attempt id arrives as
// a path parameter, and answering "retried" about a row that was never there would report
// a ledger submission that did not happen.
func (r *router) loadAnchorAttempt(c *gin.Context, id string) (models.AnchorAttempt, error) {
	var attempt models.AnchorAttempt
	if err := r.db.First(&attempt, "id = ?", id).Error; err != nil {
		fail(c, err)
		return attempt, err
	}
	return attempt, nil
}

func (r *router) adminGetConfig(c *gin.Context) {
	var items []models.SystemConfig
	if err := r.db.Order("key asc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminPatchConfig(c *gin.Context) {
	var body struct {
		Password string `json:"password"`
		Value    string `json:"value"`
	}
	if !httpx.BindJSON(c, &body) {
		return
	}
	if !r.auth.CheckPassword(c.GetString("user_id"), body.Password) {
		httpx.Error(c, http.StatusForbidden, "step_up_failed", "Recent password confirmation is required.")
		return
	}
	// Loaded before the write because an UPDATE that matches nothing still answered 200
	// "updated": a typo'd key looked like an applied change, and nothing here creates keys.
	var existing models.SystemConfig
	if err := r.db.First(&existing, "key = ?", c.Param("key")).Error; err != nil {
		fail(c, err)
		return
	}
	now := time.Now().UTC()
	if err := r.db.Model(&models.SystemConfig{}).Where("key = ?", existing.Key).
		Updates(map[string]any{"value": body.Value, "updated_by": c.GetString("user_id"), "updated_at": now}).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{
		"key": existing.Key, "value": body.Value, "previousValue": existing.Value,
		"updatedBy": c.GetString("user_id"), "updatedAt": now, "status": "updated",
	})
}

func (r *router) adminAlerts(c *gin.Context) {
	var items []models.Alert
	if err := r.db.Order("created_at desc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminPatchAlert(c *gin.Context) {
	var body struct {
		Password string `json:"password"`
		Status   string `json:"status"`
	}
	if !httpx.BindJSON(c, &body) {
		return
	}
	if !r.auth.CheckPassword(c.GetString("user_id"), body.Password) {
		httpx.Error(c, http.StatusForbidden, "step_up_failed", "Recent password confirmation is required.")
		return
	}
	// Same reason as the config key above: a bare UPDATE answers 200 whether or not an
	// alert with that id exists, and acknowledging an alert nobody can see is worse than
	// admitting the id is not there.
	var existing models.Alert
	if lookup := r.db.First(&existing, "id = ?", c.Param("id")).Error; lookup != nil {
		fail(c, lookup)
		return
	}
	if err := r.db.Model(&models.Alert{}).Where("id = ?", existing.ID).Update("status", body.Status).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"id": existing.ID, "status": body.Status})
}

// adminProvenanceRow carries the names an operator scans for and, more importantly, the
// revocation state: the raw row has a status and a nullable timestamp, which cannot tell
// an admin whether the ledger was ever told about a retraction.
type adminProvenanceRow struct {
	models.ProvenanceEvent
	ActivityTitle string `json:"activityTitle"`
	ProjectName   string `json:"projectName"`
	Revocation    string `json:"revocation"`
	ExplorerURL   string `json:"explorerUrl,omitempty"`
}

func (r *router) adminProvenanceEvents(c *gin.Context) {
	var items []adminProvenanceRow
	// Bounded like the other admin queues: this table grows with every claim version, and
	// an unbounded fetch turns the console into a memory problem.
	if err := r.db.Table("provenance_events pe").
		Select(`pe.*, a.title AS activity_title, p.name AS project_name`).
		Joins("LEFT JOIN conservation_activities a ON a.id = pe.activity_id").
		Joins("LEFT JOIN conservation_projects p ON p.id = a.project_id").
		Order("pe.created_at desc").Limit(500).Scan(&items).Error; err != nil {
		fail(c, err)
		return
	}
	for i := range items {
		items[i].Revocation = provenance.RevocationState(items[i].ProvenanceEvent)
		items[i].ExplorerURL = r.anchors.ExplorerObject(items[i].ProvenanceEvent)
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminCreditBatches(c *gin.Context) {
	var items []models.CreditBatch
	if err := r.db.Order("created_at desc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminReconcileBatch(c *gin.Context) {
	var body struct {
		Password           string `json:"password"`
		RegistryIssuanceID string `json:"registryIssuanceId"`
		SerialStart        string `json:"serialStart"`
		SerialEnd          string `json:"serialEnd"`
	}
	if !httpx.BindJSON(c, &body) {
		return
	}
	if !r.auth.CheckPassword(c.GetString("user_id"), body.Password) {
		httpx.Error(c, http.StatusForbidden, "step_up_failed", "Recent password confirmation is required.")
		return
	}
	batch, err := r.market.ReconcileCreditBatch(c.Param("id"), market.ReconcileBatchInput{
		RegistryIssuanceID: body.RegistryIssuanceID,
		SerialStart:        body.SerialStart,
		SerialEnd:          body.SerialEnd,
	})
	if err != nil {
		fail(c, err)
		return
	}
	batch = r.market.TryIssueOnChain(c.Request.Context(), batch)
	c.JSON(http.StatusOK, batch)
}

func (r *router) adminListings(c *gin.Context) {
	var items []models.MarketplaceListing
	if err := r.db.Order("created_at desc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminUpdateListing(c *gin.Context) {
	var body struct {
		Password      string `json:"password"`
		ProductType   string `json:"productType"`
		PricePerTonne string `json:"pricePerTonne"`
		Currency      string `json:"currency"`
		Status        string `json:"status"`
	}
	if !httpx.BindJSON(c, &body) {
		return
	}
	if !r.auth.CheckPassword(c.GetString("user_id"), body.Password) {
		httpx.Error(c, http.StatusForbidden, "step_up_failed", "Recent password confirmation is required.")
		return
	}
	listing, err := r.market.UpdateListing(c.GetString("user_id"), c.Param("id"), true, market.UpdateListingInput{
		ProductType:   body.ProductType,
		PricePerTonne: body.PricePerTonne,
		Currency:      body.Currency,
		Status:        body.Status,
	})
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, listing)
}

func (r *router) adminReconciliationCases(c *gin.Context) {
	items, err := r.market.ReconciliationCases()
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminResolveReconciliationCase(c *gin.Context) {
	var body struct {
		Password string `json:"password"`
		Status   string `json:"status"`
	}
	if !httpx.BindJSON(c, &body) {
		return
	}
	if !r.auth.CheckPassword(c.GetString("user_id"), body.Password) {
		httpx.Error(c, http.StatusForbidden, "step_up_failed", "Recent password confirmation is required.")
		return
	}
	record, err := r.market.ResolveReconciliationCase(c.Param("id"), body.Status)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, record)
}

func (r *router) adminForwardOrders(c *gin.Context) {
	items, err := r.market.ListAllForwardOrders()
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminPurchases(c *gin.Context) {
	var items []models.Purchase
	if err := r.db.Order("created_at desc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminRetirements(c *gin.Context) {
	var items []models.Retirement
	if err := r.db.Order("created_at desc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminFinancialImports(c *gin.Context) {
	var items []models.FinancialImport
	if err := r.db.Order("occurred_at desc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminSatellitePasses(c *gin.Context) {
	var items []models.SatellitePass
	if err := r.db.Order("created_at desc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminSyncActions(c *gin.Context) {
	var items []models.SyncAction
	if err := r.db.Order("created_at desc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminMethodologies(c *gin.Context) {
	var items []models.Methodology
	if err := r.db.Order("created_at desc").Find(&items).Error; err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) adminSearch(c *gin.Context) {
	q := c.Query("q")
	result := gin.H{"users": []models.User{}, "projects": []models.ConservationProject{}, "activities": []models.ConservationActivity{}, "proofs": []models.ProofDocument{}}
	if q != "" {
		var users []models.User
		r.db.Where("email ILIKE ? OR display_name ILIKE ?", "%"+q+"%", "%"+q+"%").Find(&users)
		result["users"] = users
		var projects []models.ConservationProject
		r.db.Where("name ILIKE ?", "%"+q+"%").Find(&projects)
		result["projects"] = projects
		var activities []models.ConservationActivity
		r.db.Where("id::text ILIKE ?", "%"+q+"%").Limit(50).Find(&activities)
		result["activities"] = activities
		var proofs []models.ProofDocument
		r.db.Where("id::text ILIKE ?", "%"+q+"%").Limit(50).Find(&proofs)
		result["proofs"] = proofs
	}
	c.JSON(http.StatusOK, result)
}

func (r *router) requireAdmin(c *gin.Context) {
	if c.GetString("user_role") != models.RoleAdmin {
		httpx.Error(c, http.StatusForbidden, "forbidden", "Platform administrator access is required.")
		c.Abort()
		return
	}
	c.Next()
}
