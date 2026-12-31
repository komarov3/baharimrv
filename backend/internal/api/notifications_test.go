package api

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/database"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/baharilink/baharimrv/internal/notifications"
	"github.com/gin-gonic/gin"
	"github.com/google/uuid"
	"gorm.io/gorm"
)

func notificationRouter(t *testing.T) (*router, *gorm.DB) {
	t.Helper()
	gin.SetMode(gin.TestMode)
	dsn := "file:" + filepath.Join(t.TempDir(), "api_notifications.db") + "?_busy_timeout=5000"
	db, err := database.Open(dsn, false)
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	return &router{db: db, notifications: notifications.NewService(db)}, db
}

func apiUser(t *testing.T, db *gorm.DB, email string) models.User {
	t.Helper()
	user := models.User{
		ID: uuid.NewString(), Email: email, PasswordHash: "x", DisplayName: "Verifier",
		Role: "independent_verifier", Status: "active", CreatedAt: time.Now().UTC(), UpdatedAt: time.Now().UTC(),
	}
	if err := db.Create(&user).Error; err != nil {
		t.Fatalf("create user: %v", err)
	}
	return user
}

// invoke drives the handler directly: the route registration is asserted separately
// by the router smoke test, and this keeps the authorisation cases readable.
func invoke(handler gin.HandlerFunc, method, path string, userID string, body any) *httptest.ResponseRecorder {
	var reader *bytes.Reader
	if body != nil {
		raw, _ := json.Marshal(body)
		reader = bytes.NewReader(raw)
	} else {
		reader = bytes.NewReader(nil)
	}
	recorder := httptest.NewRecorder()
	c, _ := gin.CreateTestContext(recorder)
	c.Request = httptest.NewRequest(method, path, reader)
	c.Request.Header.Set("Content-Type", "application/json")
	c.Set("user_id", userID)
	handler(c)
	return recorder
}

func TestListNotificationsReturnsFeedAndUnread(t *testing.T) {
	r, db := notificationRouter(t)
	user := apiUser(t, db, "list@example.co.ke")
	svc := notifications.NewService(db)
	if err := svc.Notify(nil, user.ID, "Verification approved", "approved", "verification_decision", nil); err != nil {
		t.Fatalf("notify: %v", err)
	}

	recorder := invoke(r.listNotifications, http.MethodGet, "/api/v1/notifications", user.ID, nil)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status %d body %s", recorder.Code, recorder.Body.String())
	}
	var payload struct {
		Items  []notifications.Notification `json:"items"`
		Unread int64                        `json:"unread"`
		Limit  int                          `json:"limit"`
	}
	if err := json.Unmarshal(recorder.Body.Bytes(), &payload); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if len(payload.Items) != 1 || payload.Unread != 1 || payload.Limit != 20 {
		t.Fatalf("unexpected payload: %+v", payload)
	}
	if payload.Items[0].UserID != user.ID {
		t.Fatalf("feed leaked another user: %+v", payload.Items[0])
	}
}

func TestListNotificationsIsScopedToCaller(t *testing.T) {
	r, db := notificationRouter(t)
	owner := apiUser(t, db, "owner2@example.co.ke")
	other := apiUser(t, db, "other2@example.co.ke")
	if err := notifications.NewService(db).Notify(nil, owner.ID, "t", "b", "planting_anchored", nil); err != nil {
		t.Fatalf("notify: %v", err)
	}
	recorder := invoke(r.listNotifications, http.MethodGet, "/api/v1/notifications", other.ID, nil)
	var payload struct {
		Items  []notifications.Notification `json:"items"`
		Unread int64                        `json:"unread"`
	}
	if err := json.Unmarshal(recorder.Body.Bytes(), &payload); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if len(payload.Items) != 0 || payload.Unread != 0 {
		t.Fatalf("expected an empty feed for a different user, got %+v", payload)
	}
}

func TestReadNotificationsMarksOwnRowsOnly(t *testing.T) {
	r, db := notificationRouter(t)
	owner := apiUser(t, db, "owner3@example.co.ke")
	other := apiUser(t, db, "other3@example.co.ke")
	svc := notifications.NewService(db)
	if err := svc.Notify(nil, owner.ID, "mine", "b", "certificate_issued", nil); err != nil {
		t.Fatalf("notify owner: %v", err)
	}
	if err := svc.Notify(nil, other.ID, "theirs", "b", "certificate_issued", nil); err != nil {
		t.Fatalf("notify other: %v", err)
	}
	var theirs notifications.Notification
	if err := db.Where("user_id = ?", other.ID).First(&theirs).Error; err != nil {
		t.Fatalf("read back: %v", err)
	}

	recorder := invoke(r.readNotifications, http.MethodPost, "/api/v1/notifications/read", owner.ID,
		map[string]any{"ids": []string{theirs.ID}})
	if recorder.Code != http.StatusOK {
		t.Fatalf("status %d body %s", recorder.Code, recorder.Body.String())
	}
	var payload struct {
		Marked []string `json:"marked"`
		Unread int64    `json:"unread"`
	}
	if err := json.Unmarshal(recorder.Body.Bytes(), &payload); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if len(payload.Marked) != 0 {
		t.Fatalf("a foreign notification id was marked: %+v", payload.Marked)
	}
	if payload.Unread != 1 {
		t.Fatalf("expected the caller's own unread row to remain, got %d", payload.Unread)
	}
	if err := db.First(&notifications.Notification{}, "id = ?", theirs.ID).Error; err != nil {
		t.Fatalf("foreign row vanished: %v", err)
	}
}

func TestReadNotificationsAllAndValidation(t *testing.T) {
	r, db := notificationRouter(t)
	user := apiUser(t, db, "bulk2@example.co.ke")
	svc := notifications.NewService(db)
	for i := 0; i < 2; i++ {
		if err := svc.Notify(nil, user.ID, "t", "b", "planting_anchored", nil); err != nil {
			t.Fatalf("notify: %v", err)
		}
	}

	empty := invoke(r.readNotifications, http.MethodPost, "/api/v1/notifications/read", user.ID, map[string]any{})
	if empty.Code != http.StatusUnprocessableEntity {
		t.Fatalf("expected 422 when neither ids nor all is set, got %d %s", empty.Code, empty.Body.String())
	}

	all := invoke(r.readNotifications, http.MethodPost, "/api/v1/notifications/read", user.ID, map[string]any{"all": true})
	if all.Code != http.StatusOK {
		t.Fatalf("status %d body %s", all.Code, all.Body.String())
	}
	var payload struct {
		Updated int64 `json:"updated"`
	}
	if err := json.Unmarshal(all.Body.Bytes(), &payload); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if payload.Updated != 2 {
		t.Fatalf("expected 2 rows marked, got %d", payload.Updated)
	}
	if unread, err := svc.UnreadCount(user.ID); err != nil || unread != 0 {
		t.Fatalf("expected 0 unread, got %d err=%v", unread, err)
	}
}
