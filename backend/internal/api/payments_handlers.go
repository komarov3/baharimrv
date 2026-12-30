package api

import (
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"strings"

	"github.com/baharilink/baharimrv/internal/httpx"
	"github.com/baharilink/baharimrv/internal/market"
	"github.com/gin-gonic/gin"
)

func rawCallbackBody(c *gin.Context) ([]byte, error) {
	return io.ReadAll(io.LimitReader(c.Request.Body, 2<<20))
}

func (r *router) stripeWebhook(c *gin.Context) {
	raw, err := rawCallbackBody(c)
	if err != nil {
		c.JSON(http.StatusBadRequest, gin.H{"error": "invalid body"})
		return
	}
	err = r.market.HandleStripeWebhook(c.Request.Context(), raw, c.GetHeader("Stripe-Signature"))
	if err != nil {
		switch {
		case errors.Is(err, market.ErrUnavailable):
			httpx.Error(c, http.StatusServiceUnavailable, "webhook_unavailable", "Payment webhook is temporarily unavailable.")
		case errors.Is(err, market.ErrValidation):
			httpx.Error(c, http.StatusBadRequest, "invalid_webhook", "Webhook signature or payload verification failed.")
		default:
			// 5xx asks Stripe to retry the event rather than dropping it.
			httpx.Error(c, http.StatusInternalServerError, "webhook_processing_failed", "Webhook could not be processed yet.")
		}
		return
	}
	c.JSON(http.StatusOK, gin.H{"received": true})
}

func (r *router) mpesaSTKCallback(c *gin.Context) {
	raw, err := rawCallbackBody(c)
	if err != nil {
		c.JSON(http.StatusBadRequest, gin.H{"ResultCode": 1, "ResultDesc": "Invalid body"})
		return
	}
	if err := r.market.HandleMpesaSTKCallback(c.Request.Context(), raw); err != nil {
		if errors.Is(err, market.ErrValidation) {
			c.JSON(http.StatusBadRequest, gin.H{"ResultCode": 1, "ResultDesc": "Invalid callback"})
			return
		}
		// Transient verification issue: still ack the HTTP callback so Daraja stops
		// retrying, while client status polling reconciles the order safely.
		c.JSON(http.StatusOK, gin.H{"ResultCode": 0, "ResultDesc": "Accepted"})
		return
	}
	c.JSON(http.StatusOK, gin.H{"ResultCode": 0, "ResultDesc": "Success"})
}

func (r *router) mpesaB2CResultCallback(c *gin.Context) {
	raw, err := rawCallbackBody(c)
	if err != nil || r.market.HandleMpesaB2CCallback(c.Request.Context(), raw, false) != nil {
		c.JSON(http.StatusOK, gin.H{"ResultCode": 0, "ResultDesc": "Accepted"})
		return
	}
	c.JSON(http.StatusOK, gin.H{"ResultCode": 0, "ResultDesc": "Success"})
}

func (r *router) mpesaB2CTimeoutCallback(c *gin.Context) {
	raw, err := rawCallbackBody(c)
	if err == nil {
		_ = r.market.HandleMpesaB2CCallback(c.Request.Context(), raw, true)
	}
	c.JSON(http.StatusOK, gin.H{"ResultCode": 0, "ResultDesc": "Accepted"})
}

func (r *router) paymentOrderStatus(c *gin.Context) {
	view, err := r.market.GetPaymentOrder(c.Request.Context(), c.GetString("user_id"), c.Param("id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, view)
}

func (r *router) getPayoutAccount(c *gin.Context) {
	view, err := r.market.GetPayoutAccount(c.Request.Context(), c.GetString("user_id"), c.Query("refresh") == "true")
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, view)
}

func (r *router) updatePayoutAccount(c *gin.Context) {
	var body struct {
		MpesaPhone string `json:"mpesaPhone"`
	}
	if !httpx.BindJSON(c, &body) {
		return
	}
	view, err := r.market.UpdatePayoutAccount(c.Request.Context(), c.GetString("user_id"), body.MpesaPhone)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, view)
}

func (r *router) startStripeOnboarding(c *gin.Context) {
	var body struct {
		Country string `json:"country"`
	}
	raw, err := io.ReadAll(io.LimitReader(c.Request.Body, 64*1024))
	if err != nil {
		httpx.Error(c, http.StatusUnprocessableEntity, "invalid_resource", "Request body could not be read.")
		return
	}
	if len(strings.TrimSpace(string(raw))) > 0 {
		if err := json.Unmarshal(raw, &body); err != nil {
			httpx.Error(c, http.StatusUnprocessableEntity, "invalid_resource", "Request body must be valid JSON.")
			return
		}
	}
	onboardURL, account, err := r.market.StartStripeConnectOnboarding(c.Request.Context(), c.GetString("user_id"), body.Country)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"url": onboardURL, "account": account})
}

func (r *router) projectPayouts(c *gin.Context) {
	view, err := r.market.ProjectPayouts(c.Request.Context(), c.Param("id"), c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, view)
}

func (r *router) listProjectWithdrawals(c *gin.Context) {
	items, err := r.market.ListWithdrawals(c.Request.Context(), c.Param("id"), c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) requestProjectWithdrawal(c *gin.Context) {
	var input market.WithdrawalInput
	if !httpx.BindJSON(c, &input) {
		return
	}
	item, err := r.market.RequestWithdrawal(c.Request.Context(), c.Param("id"), c.GetString("user_id"), input)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusCreated, item)
}

func (r *router) refreshWithdrawal(c *gin.Context) {
	item, err := r.market.RefreshWithdrawal(c.Request.Context(), c.GetString("user_id"), c.Param("id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, item)
}

func (r *router) adminListWithdrawals(c *gin.Context) {
	items, err := r.market.ListAllWithdrawals(c.Request.Context())
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}
