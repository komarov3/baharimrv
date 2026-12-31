package notifications

import (
	"context"
	"errors"
	"path/filepath"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/database"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
	"gorm.io/gorm"
)

// openMigratedDB runs the real embedded migrations, not AutoMigrate: the feed was
// broken precisely because no migration ever created the table the service writes.
func openMigratedDB(t *testing.T) *gorm.DB {
	t.Helper()
	dsn := "file:" + filepath.Join(t.TempDir(), "notifications.db") + "?_busy_timeout=5000"
	db, err := database.Open(dsn, false)
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	return db
}

func seedUser(t *testing.T, db *gorm.DB, email string) models.User {
	t.Helper()
	user := models.User{
		ID: uuid.NewString(), Email: email, PasswordHash: "x", DisplayName: "Field Monitor",
		Role: "field_monitor", Status: "active", CreatedAt: time.Now().UTC(), UpdatedAt: time.Now().UTC(),
	}
	if err := db.Create(&user).Error; err != nil {
		t.Fatalf("create user: %v", err)
	}
	return user
}

func TestNotifyPersistsAndListsNewestFirst(t *testing.T) {
	db := openMigratedDB(t)
	svc := NewService(db)
	user := seedUser(t, db, "monitor@example.co.ke")

	if err := svc.Notify(context.Background(), user.ID, "Anchor landed", "Record anchored on testnet", "planting_anchored", map[string]string{"txHash": "0xabc"}); err != nil {
		t.Fatalf("notify: %v", err)
	}
	time.Sleep(2 * time.Millisecond)
	if err := svc.Notify(context.Background(), user.ID, "Verification approved", "Your record was approved", "verification_decision", nil); err != nil {
		t.Fatalf("notify second: %v", err)
	}

	items, err := svc.ListForUser(user.ID, 20)
	if err != nil {
		t.Fatalf("list: %v", err)
	}
	if len(items) != 2 {
		t.Fatalf("expected 2 notifications, got %d", len(items))
	}
	if items[0].Type != "verification_decision" {
		t.Fatalf("expected newest first, got %q then %q", items[0].Type, items[1].Type)
	}
	if items[1].Data == "" || items[1].Title != "Anchor landed" || items[1].IsRead {
		t.Fatalf("unexpected first row: %+v", items[1])
	}

	unread, err := svc.UnreadCount(user.ID)
	if err != nil {
		t.Fatalf("unread: %v", err)
	}
	if unread != 2 {
		t.Fatalf("expected 2 unread, got %d", unread)
	}
}

func TestMarkReadIsScopedToTheOwner(t *testing.T) {
	db := openMigratedDB(t)
	svc := NewService(db)
	owner := seedUser(t, db, "owner@example.co.ke")
	other := seedUser(t, db, "other@example.co.ke")

	if err := svc.Notify(context.Background(), owner.ID, "t", "b", "certificate_issued", nil); err != nil {
		t.Fatalf("notify: %v", err)
	}
	var stored Notification
	if err := db.Where("user_id = ?", owner.ID).First(&stored).Error; err != nil {
		t.Fatalf("read back: %v", err)
	}

	if err := svc.MarkRead(other.ID, stored.ID); !errors.Is(err, ErrNotificationNotFound) {
		t.Fatalf("expected ErrNotificationNotFound for a non-owner, got %v", err)
	}
	if unread, _ := svc.UnreadCount(owner.ID); unread != 1 {
		t.Fatalf("another user's mark-read changed the owner's feed: unread=%d", unread)
	}

	if err := svc.MarkRead(owner.ID, stored.ID); err != nil {
		t.Fatalf("owner mark-read: %v", err)
	}
	if err := svc.MarkRead(owner.ID, stored.ID); !errors.Is(err, ErrNotificationNotFound) {
		t.Fatalf("expected re-marking a read row to report not found, got %v", err)
	}
	if unread, _ := svc.UnreadCount(owner.ID); unread != 0 {
		t.Fatalf("expected 0 unread, got %d", unread)
	}
}

func TestMarkAllReadOnlyTouchesTheCaller(t *testing.T) {
	db := openMigratedDB(t)
	svc := NewService(db)
	owner := seedUser(t, db, "bulk@example.co.ke")
	other := seedUser(t, db, "bystander@example.co.ke")
	for i := 0; i < 3; i++ {
		if err := svc.Notify(context.Background(), owner.ID, "t", "b", "planting_anchored", nil); err != nil {
			t.Fatalf("notify: %v", err)
		}
	}
	if err := svc.Notify(context.Background(), other.ID, "t", "b", "planting_anchored", nil); err != nil {
		t.Fatalf("notify other: %v", err)
	}

	updated, err := svc.MarkAllRead(owner.ID)
	if err != nil {
		t.Fatalf("mark all: %v", err)
	}
	if updated != 3 {
		t.Fatalf("expected 3 rows updated, got %d", updated)
	}
	if unread, _ := svc.UnreadCount(other.ID); unread != 1 {
		t.Fatalf("mark-all leaked into another user's feed: unread=%d", unread)
	}
}

func TestNotifyForUnknownRecipientFailsLoudly(t *testing.T) {
	db := openMigratedDB(t)
	svc := NewService(db)
	if err := svc.Notify(context.Background(), uuid.NewString(), "t", "b", "restoration_claim", nil); err == nil {
		t.Fatal("expected an error when the recipient does not exist")
	}
}

func TestListForUserCapsTheLimit(t *testing.T) {
	db := openMigratedDB(t)
	svc := NewService(db)
	user := seedUser(t, db, "cap@example.co.ke")
	if err := svc.Notify(context.Background(), user.ID, "t", "b", "planting_anchored", nil); err != nil {
		t.Fatalf("notify: %v", err)
	}
	if items, err := svc.ListForUser(user.ID, 0); err != nil || len(items) != 1 {
		t.Fatalf("limit 0 must fall back to the default page, got %d items err=%v", len(items), err)
	}
}
