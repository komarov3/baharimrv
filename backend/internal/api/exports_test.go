package api

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/database"
	"github.com/baharilink/baharimrv/internal/exports"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/gin-gonic/gin"
	"github.com/google/uuid"
)

func exportFixture(t *testing.T) (*router, *exports.Service) {
	t.Helper()
	gin.SetMode(gin.TestMode)
	dir := t.TempDir()
	dsn := "file:" + filepath.Join(dir, "api_exports.db") + "?_busy_timeout=5000"
	db, err := database.Open(dsn, false)
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	svc, err := exports.NewService(db, filepath.Join(dir, "artifacts"))
	if err != nil {
		t.Fatalf("exports service: %v", err)
	}
	return &router{db: db, exports: svc}, svc
}

func TestAdminDownloadExportServesTheRenderedFile(t *testing.T) {
	r, svc := exportFixture(t)
	user := apiUser(t, r.db, "export-admin@example.co.ke")
	if err := r.db.Create(&models.ExportJob{ID: uuid.NewString(), Requester: user.ID, Kind: "users",
		Status: "requested", CreatedAt: time.Now().UTC()}).Error; err != nil {
		t.Fatalf("queue: %v", err)
	}
	if _, err := svc.ProcessOnce(context.Background()); err != nil {
		t.Fatalf("process: %v", err)
	}
	var job models.ExportJob
	if err := r.db.Where("kind = ?", "users").First(&job).Error; err != nil {
		t.Fatalf("read job: %v", err)
	}
	if job.Status != "ready" {
		t.Fatalf("expected a ready job, got %q (%s)", job.Status, job.LastError)
	}

	recorder := httptest.NewRecorder()
	c, _ := gin.CreateTestContext(recorder)
	c.Request = httptest.NewRequest(http.MethodGet, "/api/v1/admin/exports/"+job.ID+"/download", nil)
	c.Params = gin.Params{{Key: "id", Value: job.ID}}
	r.adminDownloadExport(c)

	if recorder.Code != http.StatusOK {
		t.Fatalf("status %d body %s", recorder.Code, recorder.Body.String())
	}
	body := recorder.Body.String()
	if !strings.Contains(body, "export-admin@example.co.ke") {
		t.Fatalf("the served file is not the export: %q", body)
	}
	if got := recorder.Header().Get("Content-Disposition"); !strings.Contains(got, job.Kind+"-"+job.ID+".csv") {
		t.Fatalf("unexpected Content-Disposition %q", got)
	}
	if recorder.Header().Get("X-Export-Rows") == "" {
		t.Fatal("the row count header is missing")
	}
}

func TestAdminDownloadExportRejectsUnrenderedJobs(t *testing.T) {
	r, _ := exportFixture(t)
	user := apiUser(t, r.db, "export-waiter@example.co.ke")
	job := models.ExportJob{ID: uuid.NewString(), Requester: user.ID, Kind: "users",
		Status: "requested", CreatedAt: time.Now().UTC()}
	if err := r.db.Create(&job).Error; err != nil {
		t.Fatalf("queue: %v", err)
	}

	recorder := httptest.NewRecorder()
	c, _ := gin.CreateTestContext(recorder)
	c.Request = httptest.NewRequest(http.MethodGet, "/api/v1/admin/exports/"+job.ID+"/download", nil)
	c.Params = gin.Params{{Key: "id", Value: job.ID}}
	r.adminDownloadExport(c)
	if recorder.Code != http.StatusConflict {
		t.Fatalf("expected 409 for an unrendered job, got %d %s", recorder.Code, recorder.Body.String())
	}
	badRecorder := httptest.NewRecorder()
	bad, _ := gin.CreateTestContext(badRecorder)
	bad.Request = httptest.NewRequest(http.MethodGet, "/api/v1/admin/exports/not-a-uuid/download", nil)
	bad.Params = gin.Params{{Key: "id", Value: "../../etc/passwd"}}
	r.adminDownloadExport(bad)
	if badRecorder.Code != http.StatusNotFound {
		t.Fatalf("a non-uuid id must 404, got %d", badRecorder.Code)
	}
}

func TestAdminExportKindsListsSupportedProjections(t *testing.T) {
	r, _ := exportFixture(t)
	recorder := httptest.NewRecorder()
	c, _ := gin.CreateTestContext(recorder)
	c.Request = httptest.NewRequest(http.MethodGet, "/api/v1/admin/export-kinds", nil)
	r.adminExportKinds(c)
	var payload struct {
		Items []string `json:"items"`
	}
	if err := json.Unmarshal(recorder.Body.Bytes(), &payload); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if len(payload.Items) != len(exports.Kinds()) || payload.Items[0] != "activities" {
		t.Fatalf("unexpected kinds %v", payload.Items)
	}
}
