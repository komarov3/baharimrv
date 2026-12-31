package market

import (
	"bytes"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/database"
	"github.com/baharilink/baharimrv/internal/evidence"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
	"gorm.io/gorm"
)

func certificateService(t *testing.T) (*Service, *evidence.Store, *gorm.DB) {
	t.Helper()
	db, err := database.Open("file:"+filepath.Join(t.TempDir(), "certificates.db")+"?_busy_timeout=5000", false)
	if err != nil {
		t.Fatalf("open db: %v", err)
	}
	t.Cleanup(func() {
		if handle, err := db.DB(); err == nil {
			_ = handle.Close()
		}
	})
	store, err := evidence.NewStore(filepath.Join(t.TempDir(), "evidence"), 1<<20)
	if err != nil {
		t.Fatalf("evidence store: %v", err)
	}
	service := NewService(db, nil, nil, nil, "sandbox", "sandbox")
	service.SetEvidenceStore(store, evidence.NewPruner(store, db, 24*time.Hour))
	return service, store, db
}

func seedBatch(t *testing.T, db *gorm.DB) models.CreditBatch {
	t.Helper()
	batch := models.CreditBatch{
		ID: uuid.NewString(), ProjectID: uuid.NewString(), RegistryIssuanceID: "VERRA-" + uuid.NewString(),
		RegistryName: "VCS", Vintage: 2026, SerialStart: "100", SerialEnd: "199",
		Quantity: "100.000000", AvailableQuantity: "100.000000", Status: "issued", AdapterMode: "sandbox",
	}
	if err := db.Create(&batch).Error; err != nil {
		t.Fatalf("seed batch: %v", err)
	}
	return batch
}

func stored(t *testing.T, store *evidence.Store, uri string) bool {
	t.Helper()
	handle, _, err := store.Open(uri)
	if err == nil {
		_ = handle.Close()
		return true
	}
	if errors.Is(err, evidence.ErrUnknownFile) {
		return false
	}
	t.Fatalf("read stored certificate %q: %v", uri, err)
	return false
}

// A batch carries one certificate URI, so the replaced PDF was reachable only through
// the row that used to name it. Nothing else could ever ask for those bytes again.
func TestAttachBatchCertificateRemovesTheCertificateItReplaced(t *testing.T) {
	service, store, db := certificateService(t)
	batch := seedBatch(t, db)

	first, err := service.AttachBatchCertificate("", batch.ID, true, "v1.pdf", "application/pdf",
		strings.NewReader("the first issued certificate"))
	if err != nil {
		t.Fatalf("first attach: %v", err)
	}
	replaced := first.CertificateURI
	if replaced == "" || !stored(t, store, replaced) {
		t.Fatalf("first certificate = %q, not stored", replaced)
	}

	second, err := service.AttachBatchCertificate("", batch.ID, true, "v2.pdf", "application/pdf",
		strings.NewReader("the corrected certificate"))
	if err != nil {
		t.Fatalf("second attach: %v", err)
	}
	if second.CertificateURI == replaced {
		t.Fatal("the re-upload did not replace the stored certificate")
	}
	if stored(t, store, replaced) {
		t.Error("the superseded certificate is still on disk")
	}
	if !stored(t, store, second.CertificateURI) {
		t.Error("the replacement certificate was not stored")
	}
	if second.CertificateName != "v2.pdf" || second.CertificateSHA256 == "" {
		t.Fatalf("replacement metadata = %+v", second)
	}
}

// The upload lands before the row is rewritten. If the write fails, the new object has
// no row that names it, and every refused upload would add another permanent file.
func TestAttachBatchCertificateRemovesTheUploadWhenTheRowRefusesIt(t *testing.T) {
	service, store, db := certificateService(t)
	batch := seedBatch(t, db)
	if err := db.Exec("ALTER TABLE credit_batches DROP COLUMN certificate_name").Error; err != nil {
		t.Fatalf("make the certificate write fail: %v", err)
	}

	_, err := service.AttachBatchCertificate("", batch.ID, true, "orphan.pdf", "application/pdf",
		strings.NewReader("a certificate whose row could not be updated"))
	if err == nil {
		t.Fatal("the update should have failed")
	}
	var leftovers []models.CreditBatch
	if err := db.Find(&leftovers).Error; err != nil {
		t.Fatalf("read batches: %v", err)
	}
	if len(leftovers) != 1 || leftovers[0].CertificateURI != "" {
		t.Fatalf("batch rows after the refused write: %+v", leftovers)
	}
	// The store must hold nothing at all: no renamed object and no scratch file. This
	// is checked before any sweep runs, because the point is that the upload path
	// cleaned up after itself rather than leaving it for a later pass.
	found := []string{}
	if err := filepath.Walk(store.Root(), func(path string, info os.FileInfo, err error) error {
		if err != nil {
			return err
		}
		if !info.IsDir() {
			found = append(found, path)
		}
		return nil
	}); err != nil {
		t.Fatalf("walk the evidence root: %v", err)
	}
	if len(found) != 0 {
		t.Fatalf("a refused certificate write left bytes behind: %v", found)
	}
}

func TestOpenBatchCertificateAfterReplacement(t *testing.T) {
	service, _, db := certificateService(t)
	batch := seedBatch(t, db)
	if _, err := service.AttachBatchCertificate("", batch.ID, true, "old.pdf", "application/pdf",
		bytes.NewReader([]byte("first certificate"))); err != nil {
		t.Fatalf("first attach: %v", err)
	}
	latest, err := service.AttachBatchCertificate("", batch.ID, true, "new.pdf", "application/pdf",
		bytes.NewReader([]byte("second certificate")))
	if err != nil {
		t.Fatalf("second attach: %v", err)
	}
	handle, size, opened, err := service.OpenBatchCertificate("", batch.ID, true)
	if err != nil {
		t.Fatalf("open certificate: %v", err)
	}
	defer handle.Close()
	if opened.CertificateURI != latest.CertificateURI || size != int64(len("second certificate")) {
		t.Fatalf("served %q of %d bytes, want the replacement", opened.CertificateURI, size)
	}
}
