package auth

import (
	"errors"
	"path/filepath"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/database"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
	"golang.org/x/crypto/bcrypt"
)

func TestSetPasswordFederatedAndLocal(t *testing.T) {
	db, err := database.Open("file:"+filepath.Join(t.TempDir(), "auth.db")+"?_busy_timeout=5000", false)
	if err != nil {
		t.Fatalf("open db: %v", err)
	}
	svc := NewService(db, nil, time.Hour, 24*time.Hour)
	stepUp := NewStepUp(db, svc)
	now := time.Now().UTC()

	fed := models.User{
		ID: uuid.NewString(), Email: "fed@example.test", PasswordHash: FederatedOnlyPasswordHash,
		DisplayName: "Federated", Role: models.RoleBuyer, Status: models.IdentityActive,
		CreatedAt: now, UpdatedAt: now,
	}
	if err := db.Create(&fed).Error; err != nil {
		t.Fatalf("create federated user: %v", err)
	}
	const fedPassword = "Federated-New-Pass-99"
	if err := svc.SetPassword(fed.ID, "", fedPassword); err != nil {
		t.Fatalf("federated initial SetPassword: %v", err)
	}
	if !svc.CheckPassword(fed.ID, fedPassword) {
		t.Fatal("CheckPassword failed after federated password set")
	}
	ticket, err := stepUp.Issue(fed.ID, fedPassword, "rotate_identity")
	if err != nil {
		t.Fatalf("step-up issue with new password: %v", err)
	}
	if err := stepUp.Consume(fed.ID, ticket.StepUpCode, "rotate_identity"); err != nil {
		t.Fatalf("step-up consume: %v", err)
	}

	hash, err := bcrypt.GenerateFromPassword([]byte("Original-Local-Pass-1"), 12)
	if err != nil {
		t.Fatal(err)
	}
	local := models.User{
		ID: uuid.NewString(), Email: "local@example.test", PasswordHash: string(hash),
		DisplayName: "Local", Role: models.RoleBuyer, Status: models.IdentityActive,
		CreatedAt: now, UpdatedAt: now,
	}
	if err := db.Create(&local).Error; err != nil {
		t.Fatalf("create local user: %v", err)
	}

	if err := svc.SetPassword(local.ID, "Wrong-Current-Pass", "Changed-Local-Pass-22"); !errors.Is(err, ErrInvalidCurrentPassword) {
		t.Fatalf("expected ErrInvalidCurrentPassword, got %v", err)
	}
	var after models.User
	if err := db.First(&after, "id = ?", local.ID).Error; err != nil {
		t.Fatal(err)
	}
	if after.PasswordHash != local.PasswordHash {
		t.Fatal("password hash changed despite wrong current password")
	}

	if err := svc.SetPassword(local.ID, "Original-Local-Pass-1", "short"); !errors.Is(err, ErrInvalidNewPassword) {
		t.Fatalf("expected ErrInvalidNewPassword for short password, got %v", err)
	}
	if err := db.First(&after, "id = ?", local.ID).Error; err != nil {
		t.Fatal(err)
	}
	if after.PasswordHash != local.PasswordHash {
		t.Fatal("password hash changed despite invalid new password length")
	}

	if err := svc.SetPassword(local.ID, "Original-Local-Pass-1", "Changed-Local-Pass-22"); err != nil {
		t.Fatalf("local SetPassword with correct current password: %v", err)
	}
	if !svc.CheckPassword(local.ID, "Changed-Local-Pass-22") || svc.CheckPassword(local.ID, "Original-Local-Pass-1") {
		t.Fatal("local password not updated correctly")
	}
}
