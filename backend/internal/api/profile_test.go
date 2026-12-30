package api

import (
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/models"
)

func TestPlatformsIncludesLinkID(t *testing.T) {
	now := time.Now().UTC()
	links := []models.ExternalIdentity{
		{ID: "link-1", UserID: "user-1", Issuer: "https://jahazi.example.com", Subject: "sub-1", CreatedAt: now},
		{ID: "link-2", UserID: "user-1", Issuer: "https://bahari.example.com", Subject: "sub-2", CreatedAt: now, RevokedAt: &now},
	}
	views := platforms(links)
	if len(views) != 2 {
		t.Fatalf("expected 2 platforms, got %d", len(views))
	}
	if views[0].ID != "link-1" || views[1].ID != "link-2" {
		t.Fatalf("expected link IDs to be populated, got %+v", views)
	}
	if views[1].Status != "revoked" {
		t.Fatalf("expected revoked status, got %s", views[1].Status)
	}
}
