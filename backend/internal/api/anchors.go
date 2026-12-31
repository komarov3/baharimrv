package api

import (
	"errors"
	"net/http"

	"github.com/baharilink/baharimrv/internal/httpx"
	"github.com/baharilink/baharimrv/internal/provenance"
	"github.com/gin-gonic/gin"
)

// adminRevokeAnchor records an AnchorRevoked decision for one anchored claim.
//
// The on-chain anchor is a frozen object, so revocation cannot be a mutation: notary
// publishes an event and the anchor keeps reading revoked=false forever. That makes this
// row the only place a retraction exists, which is why the reason is required, why the
// publication outcome is returned instead of assumed, and why it sits behind an admin
// gate with a password confirmation.
func (r *router) adminRevokeAnchor(c *gin.Context) {
	var body struct {
		Password string `json:"password"`
		Reason   string `json:"reason"`
	}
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
	event, err := r.anchors.Revoke(c.Request.Context(), id, c.GetString("user_id"), body.Reason)
	if err != nil {
		failRevoke(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{
		"eventId":         event.ID,
		"activityId":      event.ActivityID,
		"status":          event.Status,
		"revocation":      provenance.RevocationState(event),
		"revokedAt":       event.RevokedAt,
		"transactionRef":  event.RevokeTxRef,
		"revocationError": event.RevokeError,
		"explorerUrl":     r.anchors.ExplorerObject(event),
	})
}

// failRevoke maps the revocation lifecycle sentinels to the two conflicts an operator
// needs to distinguish. Anything else, including the validation error for a missing
// reason, already has a status mapping in fail().
func failRevoke(c *gin.Context, err error) {
	switch {
	case errors.Is(err, provenance.ErrNotFound):
		httpx.Error(c, http.StatusNotFound, "not_found", "No such provenance event.")
	case errors.Is(err, provenance.ErrAlreadyRevoked):
		httpx.Error(c, http.StatusConflict, "already_revoked", "This claim has already been revoked.")
	case errors.Is(err, provenance.ErrNotRevocable):
		httpx.Error(c, http.StatusConflict, "not_anchored",
			"Only an anchored, superseded or disputed claim can be revoked; this one never reached the ledger.")
	default:
		fail(c, err)
	}
}
