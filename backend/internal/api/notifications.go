package api

import (
	"net/http"
	"strconv"

	"github.com/baharilink/baharimrv/internal/httpx"
	"github.com/baharilink/baharimrv/internal/notifications"
	"github.com/gin-gonic/gin"
)

// listNotifications is the in-app feed. The unread count rides along so a badge
// does not cost a second round trip on a field connection.
func (r *router) listNotifications(c *gin.Context) {
	userID := c.GetString("user_id")
	limit, err := strconv.Atoi(c.DefaultQuery("limit", "20"))
	if err != nil || limit <= 0 || limit > 100 {
		limit = 20
	}
	items, err := r.notifications.ListForUser(userID, limit)
	if err != nil {
		fail(c, err)
		return
	}
	unread, err := r.notifications.UnreadCount(userID)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items, "unread": unread, "limit": limit})
}

// readNotificationsRequest marks either specific rows or the whole feed. One
// route for both avoids an id-in-path route that a field client would have to
// call once per notification.
type readNotificationsRequest struct {
	IDs []string `json:"ids"`
	All bool     `json:"all"`
}

func (r *router) readNotifications(c *gin.Context) {
	var body readNotificationsRequest
	if !httpx.BindJSON(c, &body) {
		return
	}
	userID := c.GetString("user_id")
	if body.All {
		updated, err := r.notifications.MarkAllRead(userID)
		if err != nil {
			fail(c, err)
			return
		}
		c.JSON(http.StatusOK, gin.H{"updated": updated})
		return
	}
	if len(body.IDs) == 0 {
		httpx.Error(c, http.StatusUnprocessableEntity, "ids_required", "Provide a list of notification ids or set all to true.")
		return
	}
	marked := make([]string, 0, len(body.IDs))
	for _, id := range body.IDs {
		if err := r.notifications.MarkRead(userID, id); err != nil {
			if err == notifications.ErrNotificationNotFound {
				continue
			}
			fail(c, err)
			return
		}
		marked = append(marked, id)
	}
	remaining, err := r.notifications.UnreadCount(userID)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"marked": marked, "unread": remaining})
}
