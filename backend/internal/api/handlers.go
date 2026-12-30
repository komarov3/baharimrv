package api

import (
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"math"
	"net/http"
	"strconv"
	"strings"
	"time"
	"unicode"

	"github.com/baharilink/baharimrv/internal/auth"
	"github.com/baharilink/baharimrv/internal/domain"
	"github.com/baharilink/baharimrv/internal/evidence"
	"github.com/baharilink/baharimrv/internal/geo"
	"github.com/baharilink/baharimrv/internal/httpx"
	"github.com/baharilink/baharimrv/internal/identity"
	"github.com/baharilink/baharimrv/internal/market"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/baharilink/baharimrv/internal/mrv"
	"github.com/baharilink/baharimrv/internal/proof"
	"github.com/baharilink/baharimrv/internal/provenance"
	"github.com/baharilink/baharimrv/internal/satellite"
	"github.com/gin-gonic/gin"
	"gorm.io/datatypes"
	"gorm.io/gorm"
)

func (r *router) listProjects(c *gin.Context) {
	table, err := r.projects.ProjectsTable(c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, table)
}

// addPlot registers one more parcel on a project the caller manages.
func (r *router) addPlot(c *gin.Context) {
	var input mrv.PlotInput
	if !httpx.BindJSON(c, &input) {
		return
	}
	plot, err := r.projects.AddPlot(c.Param("id"), c.GetString("user_id"), input)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusCreated, gin.H{
		"id": plot.ID, "projectId": plot.ProjectID, "siteId": plot.SiteID, "code": plot.Code,
		"latitude": plot.Latitude, "longitude": plot.Longitude, "areaHectares": plot.AreaHectares,
		"assignedMonitorId": plot.AssignedMonitorID, "boundary": plot.Boundary, "gpsAccuracyM": plot.GpsAccuracyM,
	})
}

// syncDelta is the offline client's change feed since its last cursor.
func (r *router) syncDelta(c *gin.Context) {
	since, err := time.Parse(time.RFC3339, c.Query("since"))
	if err != nil {
		httpx.Error(c, http.StatusUnprocessableEntity, "invalid_cursor", "A since parameter in RFC3339 format is required.")
		return
	}
	delta, err := r.projects.Delta(c.GetString("user_id"), since)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, delta)
}

// createMonitoringRecord is the online single-record form of the sync batch, so a
// connected client does not have to build a batch envelope.
func (r *router) createMonitoringRecord(c *gin.Context) {
	var payload mrv.Payload
	if !httpx.BindJSON(c, &payload) {
		return
	}
	payload.ActivityID = c.Param("id")
	response, err := r.projects.SyncBatch(c.Request.Context(), c.GetString("user_id"), mrv.Batch{
		Actions: []mrv.Action{{Type: "monitoring_record", Record: payload}},
	})
	if err != nil {
		fail(c, err)
		return
	}
	if len(response.Results) == 0 {
		fail(c, errors.New("the record was not accepted"))
		return
	}
	result := response.Results[0]
	if result.Error != "" {
		if result.Error == mrv.ForbiddenPublicMessage {
			httpx.Error(c, http.StatusForbidden, "forbidden", result.Error)
			return
		}
		httpx.Error(c, http.StatusConflict, "sync_conflict", result.Error)
		return
	}
	c.JSON(http.StatusCreated, result)
}

// anchorStatus answers what the chain currently says about one achievement event.
func (r *router) anchorStatus(c *gin.Context) {
	status, err := r.anchors.AnchorStatus(c.Param("id"))
	if err != nil {
		fail(c, err)
		return
	}
	if err := r.projects.AssertActivityAccess(c.GetString("user_id"), status.ActivityID); err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, status)
}

func (r *router) createProject(c *gin.Context) {
	var input mrv.ProjectInput
	if !httpx.BindJSON(c, &input) {
		return
	}
	project, err := r.projects.CreateProject(c.GetString("user_id"), input, false)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusCreated, project)
}

func (r *router) dashboard(c *gin.Context) {
	dashboard, err := r.projects.Dashboard(c.Param("id"), c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, dashboard)
}

func (r *router) createActivity(c *gin.Context) {
	var input mrv.ActivityInput
	if !httpx.BindJSON(c, &input) {
		return
	}
	input.ProjectID = c.Param("id")
	activity, err := r.projects.CreateActivity(c.GetString("user_id"), input)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusCreated, activity)
}

func (r *router) wallet(c *gin.Context) {
	wallet, err := r.market.Wallet(c.Param("id"), c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, wallet)
}

func (r *router) reconciliation(c *gin.Context) {
	reconciliation, err := r.market.Reconciliation(c.Param("id"), c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, reconciliation)
}

func (r *router) syncBatch(c *gin.Context) {
	var batch mrv.Batch
	if !httpx.BindJSON(c, &batch) {
		return
	}
	response, err := r.projects.SyncBatch(c.Request.Context(), c.GetString("user_id"), batch)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, response)
}

// uploadEvidence accepts one media file for an already-synchronised record. The
// manifest hash is verified by the store while the bytes stream, never trusted.
func (r *router) uploadEvidence(c *gin.Context) {
	file, err := c.FormFile("file")
	if err != nil {
		httpx.Error(c, http.StatusBadRequest, "evidence_required", "A multipart file field named \"file\" is required.")
		return
	}
	upload, err := file.Open()
	if err != nil {
		fail(c, err)
		return
	}
	manifest := mrv.EvidenceManifestItem{
		Name:      file.Filename,
		Kind:      strings.TrimSpace(c.PostForm("kind")),
		MediaType: file.Header.Get("Content-Type"),
		Size:      file.Size,
		SHA256:    strings.TrimSpace(c.PostForm("sha256")),
	}
	meta := mrv.EvidenceUploadMeta{Transcription: c.PostForm("transcription")}
	if raw := strings.TrimSpace(c.PostForm("capturedAt")); raw != "" {
		parsed, err := time.Parse(time.RFC3339, raw)
		if err != nil {
			_ = upload.Close()
			httpx.Error(c, http.StatusBadRequest, "invalid_resource", "capturedAt must be a valid RFC3339 timestamp.")
			return
		}
		utc := parsed.UTC()
		meta.CapturedAt = &utc
	}
	if raw := strings.TrimSpace(c.PostForm("latitude")); raw != "" {
		value, err := strconv.ParseFloat(raw, 64)
		if err != nil || math.IsNaN(value) || math.IsInf(value, 0) || value < -90 || value > 90 {
			_ = upload.Close()
			httpx.Error(c, http.StatusBadRequest, "invalid_resource", "latitude must be a number between -90 and 90.")
			return
		}
		meta.Latitude = &value
	}
	if raw := strings.TrimSpace(c.PostForm("longitude")); raw != "" {
		value, err := strconv.ParseFloat(raw, 64)
		if err != nil || math.IsNaN(value) || math.IsInf(value, 0) || value < -180 || value > 180 {
			_ = upload.Close()
			httpx.Error(c, http.StatusBadRequest, "invalid_resource", "longitude must be a number between -180 and 180.")
			return
		}
		meta.Longitude = &value
	}
	object, err := r.projects.UploadEvidenceWithMetadata(c.GetString("user_id"), c.Param("id"), manifest, meta, upload)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusCreated, gin.H{"id": object.ID, "sha256": object.SHA256, "status": "stored"})
}

// signMonitorAttestation signs a monitor capture payload with the caller's
// custodial identity key. The signature verifies against the exact canonical
// attestation payload used by batch synchronisation.
func (r *router) signMonitorAttestation(c *gin.Context) {
	var payload mrv.Payload
	if !httpx.BindJSON(c, &payload) {
		return
	}
	did, signature, err := r.projects.SignMonitorAttestation(c.GetString("user_id"), payload)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"identityDid": did, "signature": signature})
}

func (r *router) activityProvenance(c *gin.Context) {
	view, err := r.projects.ProvenanceView(c.Param("id"), c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, view)
}

type activityDetailView struct {
	ID                 string                      `json:"id"`
	ProjectID          string                      `json:"projectId"`
	PlotID             string                      `json:"plotId"`
	ActivityType       string                      `json:"activityType"`
	Title              string                      `json:"title"`
	CanManage          bool                        `json:"canManage"`
	ActivityEvidence   []models.ActivityEvidence   `json:"activityEvidence"`
	NDVI               *satellite.ActivityNdviView `json:"ndvi,omitempty"`
	Status             string                      `json:"status"`
	MethodologyVersion string                      `json:"methodologyVersion,omitempty"`
	PeriodStart        *time.Time                  `json:"periodStart,omitempty"`
	PeriodEnd          *time.Time                  `json:"periodEnd,omitempty"`
	Record             *monitoringRecordView       `json:"record,omitempty"`
	Provenance         *provView                   `json:"provenance,omitempty"`
	Measurements       map[string]any              `json:"measurements,omitempty"`
}

type monitoringRecordView struct {
	ID                    string         `json:"id"`
	ClientID              string         `json:"clientId"`
	MonitorID             string         `json:"monitorId"`
	Signed                bool           `json:"signed"`
	LowAccuracy           bool           `json:"lowAccuracy"`
	CoordinateSource      string         `json:"coordinateSource"`
	CoordinateFlagLevel   string         `json:"coordinateFlagLevel"`
	PlotContainment       string         `json:"plotContainment"`
	PlotContainmentBasis  string         `json:"plotContainmentBasis"`
	DistanceOutsideMeters *float64       `json:"distanceOutsideMeters"`
	CoordinateFlagLabel   string         `json:"coordinateFlagLabel"`
	ContentCommitment     string         `json:"contentCommitment"`
	SyncStatus            string         `json:"syncStatus"`
	AliveCount            int            `json:"aliveCount"`
	PlantedCount          int            `json:"plantedCount"`
	AverageHeightMetres   string         `json:"averageHeightMetres"`
	Species               string         `json:"species"`
	Latitude              float64        `json:"latitude"`
	Longitude             float64        `json:"longitude"`
	GPSAccuracyMeters     float64        `json:"gpsAccuracyMeters"`
	MethodologyVersion    string         `json:"methodologyVersion"`
	DeviceTimestamp       time.Time      `json:"deviceTimestamp"`
	ServerReceiptTime     time.Time      `json:"serverReceiptTime"`
	Observations          string         `json:"observations,omitempty"`
	AttestationStatement  string         `json:"attestationStatement,omitempty"`
	Evidence              []evidenceView `json:"evidence"`
}

type evidenceView struct {
	ID            string    `json:"id"`
	Kind          string    `json:"kind"`
	SHA256        string    `json:"sha256"`
	MediaType     string    `json:"mediaType"`
	CapturedAt    time.Time `json:"capturedAt"`
	Latitude      *float64  `json:"latitude,omitempty"`
	Longitude     *float64  `json:"longitude,omitempty"`
	Transcription string    `json:"transcription,omitempty"`
	// url is the relative API path a client fetches to stream this evidence
	// object's bytes; access is gated by the activity the record belongs to.
	URL string `json:"url"`
}

type provView struct {
	Status      string `json:"status"`
	Network     string `json:"network,omitempty"`
	ExplorerURL string `json:"explorerUrl,omitempty"`
	ObjectID    string `json:"objectId,omitempty"`
}

// firstSpecies decodes a record's species JSON, which may be stored as a JSON
// array of species names, a bare JSON string, or a non-JSON string.
func firstSpecies(raw datatypes.JSON) string {
	if len(raw) == 0 {
		return ""
	}
	var arr []string
	if err := json.Unmarshal(raw, &arr); err == nil && len(arr) > 0 {
		return arr[0]
	}
	// Stored as a bare string (old records and seed records).
	var s string
	if err := json.Unmarshal(raw, &s); err == nil {
		return s
	}
	return string(raw)
}

// activityDetail bundles the monitoring record fields, evidence and the latest
// provenance event for a single activity in one round trip, so a mobile client
// does not have to chase three endpoints to render its detail screen.
func (r *router) activityDetail(c *gin.Context) {
	userID := c.GetString("user_id")
	activityID := c.Param("id")

	if err := r.projects.AssertActivityAccess(userID, activityID); err != nil {
		fail(c, err)
		return
	}

	var activity models.ConservationActivity
	if err := r.db.Where("id = ?", activityID).First(&activity).Error; err != nil {
		fail(c, mrv.ErrNotFound)
		return
	}

	photos, err := r.projects.ActivityEvidenceFor(activityID)
	if err != nil {
		fail(c, err)
		return
	}
	view := activityDetailView{
		ActivityEvidence: photos,
		ID:               activity.ID, ProjectID: activity.ProjectID, PlotID: activity.PlotID,
		ActivityType: activity.ActivityType, Title: activity.Title, Status: activity.Status,
		CanManage:          r.projects.AssertProjectManager(userID, activity.ProjectID) == nil,
		MethodologyVersion: activity.MethodologyVersion,
		PeriodStart:        &activity.ReportingPeriodStart, PeriodEnd: &activity.ReportingPeriodEnd,
	}
	if activity.ActivityType == "planting" {
		ndvi, err := r.satellite.ActivityNdvi(activity.ID)
		if err != nil {
			fail(c, err)
			return
		}
		view.NDVI = &ndvi
	}
	if len(activity.Measurements) > 0 {
		var measurements map[string]any
		if err := json.Unmarshal(activity.Measurements, &measurements); err == nil {
			view.Measurements = measurements
		}
	}

	// Load monitoring records. If the lookup fails the record stays nil.
	if records, err := r.projects.RecordsFor(activityID); err == nil && len(records) > 0 {
		rv := r.buildMonitoringRecordView(records[0], r.plotReferenceForPlotID(activity.PlotID))
		view.Record = &rv
	}

	// Load latest provenance event. If the lookup fails provenance stays nil.
	if events, err := r.anchors.Events(activityID); err == nil && len(events) > 0 {
		latest := events[len(events)-1]
		pv := &provView{
			Status:  latest.Status,
			Network: r.anchors.PublicNetwork(),
		}
		if latest.Status == provenance.StatusAnchored {
			pv.ExplorerURL = r.anchors.ExplorerObject(latest)
			pv.ObjectID = latest.ObjectID
		}
		view.Provenance = pv
	}

	c.JSON(http.StatusOK, view)
}

func (r *router) buildMonitoringRecordView(rec models.MonitoringRecord, ref geo.PlotReference) monitoringRecordView {
	coordinateSource := rec.CoordinateSource
	if coordinateSource == "" {
		coordinateSource = "unrecorded"
	}
	flag := geo.EvaluateCoordinateFlag(ref, rec.Latitude, rec.Longitude, rec.GPSAccuracyMeters, coordinateSource)
	view := monitoringRecordView{
		ID: rec.ID, ClientID: rec.ClientID, MonitorID: rec.MonitorID,
		Signed: rec.Signed, LowAccuracy: rec.GPSAccuracyMeters > 100,
		CoordinateSource: coordinateSource, ContentCommitment: rec.ContentCommitment,
		CoordinateFlagLevel: flag.Level, PlotContainment: flag.Containment,
		PlotContainmentBasis: flag.ContainmentBasis, DistanceOutsideMeters: flag.DistanceOutsideMeters,
		CoordinateFlagLabel: flag.Label,
		SyncStatus:          rec.SyncStatus,
		AliveCount:          rec.AliveCount, PlantedCount: rec.PlantedCount,
		AverageHeightMetres: rec.AverageHeightMetres,
		Species:             firstSpecies(rec.Species),
		Latitude:            rec.Latitude, Longitude: rec.Longitude,
		GPSAccuracyMeters:  rec.GPSAccuracyMeters,
		MethodologyVersion: rec.MethodologyVersion,
		DeviceTimestamp:    rec.DeviceTimestamp, ServerReceiptTime: rec.ServerReceiptTime,
		Observations: rec.Observations, AttestationStatement: rec.Attestation,
		Evidence: []evidenceView{},
	}
	var evidenceObjects []models.EvidenceObject
	if err := r.db.Where("monitoring_record_id = ?", rec.ID).Order("created_at asc").Find(&evidenceObjects).Error; err == nil {
		for _, e := range evidenceObjects {
			view.Evidence = append(view.Evidence, evidenceView{
				ID: e.ID, Kind: e.Kind, SHA256: e.SHA256, MediaType: e.MediaType,
				CapturedAt: e.CapturedAt, Latitude: e.Latitude, Longitude: e.Longitude,
				Transcription: e.Transcription,
				URL:           "api/v1/monitoring-records/evidence/" + e.ID,
			})
		}
	}
	return view
}

func (r *router) plotReferenceForPlotID(plotID string) geo.PlotReference {
	if plotID == "" {
		return geo.PlotReference{Basis: geo.BasisNone}
	}
	var plot models.Plot
	if err := r.db.Select("id", "boundary", "latitude", "longitude", "area_hectares").Where("id = ?", plotID).First(&plot).Error; err != nil {
		return geo.PlotReference{Basis: geo.BasisNone}
	}
	return geo.BuildPlotReference(plot.Boundary, plot.Latitude, plot.Longitude, plot.AreaHectares)
}

func (r *router) plotReferenceForActivity(activityID string) geo.PlotReference {
	var activity models.ConservationActivity
	if err := r.db.Select("id", "plot_id").Where("id = ?", activityID).First(&activity).Error; err != nil {
		return geo.PlotReference{Basis: geo.BasisNone}
	}
	return r.plotReferenceForPlotID(activity.PlotID)
}

// activityMonitoringRecords lists every monitoring record for an activity the
// caller can read (including the verifier assigned to a verification request).
func (r *router) activityMonitoringRecords(c *gin.Context) {
	userID := c.GetString("user_id")
	activityID := c.Param("id")
	if err := r.projects.AssertActivityAccess(userID, activityID); err != nil {
		fail(c, err)
		return
	}
	records, err := r.projects.RecordsFor(activityID)
	if err != nil {
		fail(c, err)
		return
	}
	ref := r.plotReferenceForActivity(activityID)
	views := make([]monitoringRecordView, 0, len(records))
	for _, rec := range records {
		views = append(views, r.buildMonitoringRecordView(rec, ref))
	}
	c.JSON(http.StatusOK, views)
}

// evidenceMedia streams one stored evidence object's bytes to a caller who can
// already access the activity the evidence belongs to. The monitoring record is
// the bridge from an evidence object to its activity for the access check, so a
// leaked evidence id can never read media from a project the user does not own.
func (r *router) evidenceMedia(c *gin.Context) {
	userID := c.GetString("user_id")
	evidenceID := c.Param("id")

	var evidenceObject models.EvidenceObject
	if err := r.db.Where("id = ?", evidenceID).First(&evidenceObject).Error; err != nil {
		fail(c, mrv.ErrNotFound)
		return
	}

	var record models.MonitoringRecord
	if err := r.db.Where("id = ?", evidenceObject.MonitoringRecordID).First(&record).Error; err != nil {
		fail(c, mrv.ErrNotFound)
		return
	}

	if err := r.projects.AssertActivityAccess(userID, record.ActivityID); err != nil {
		fail(c, err)
		return
	}

	body, size, err := r.evidence.Open(evidenceObject.StorageURI)
	if err != nil {
		fail(c, err)
		return
	}
	defer body.Close()

	mediaType := evidenceObject.MediaType
	if mediaType == "" {
		mediaType = "application/octet-stream"
	}
	c.DataFromReader(http.StatusOK, size, mediaType, body, nil)
}

func (r *router) completeActivity(c *gin.Context) {
	activity, event, err := r.projects.Complete(c.Request.Context(), c.Param("id"), c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"activity": activity, "event": event})
}

func (r *router) retryAnchor(c *gin.Context) {
	event, err := r.projects.RetryAnchor(c.Request.Context(), c.Param("id"), c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"status": event.Status, "event": event})
}

func (r *router) disputeActivity(c *gin.Context) {
	var request struct {
		Reason string `json:"reason"`
	}
	if !httpx.BindJSON(c, &request) {
		return
	}
	if strings.TrimSpace(request.Reason) == "" {
		httpx.Error(c, http.StatusUnprocessableEntity, "reason_required", "A dispute must state what is contested.")
		return
	}
	dispute, err := r.verification.Dispute(c.Param("id"), c.GetString("user_id"), request.Reason)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusCreated, dispute)
}

func (r *router) assignVerifier(c *gin.Context) {
	var request struct {
		VerifierID string `json:"verifierId"`
	}
	if !httpx.BindJSON(c, &request) {
		return
	}
	requested, err := r.verification.Assign(c.Request.Context(), c.Param("id"), c.GetString("user_id"), request.VerifierID)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusCreated, requested)
}

func (r *router) projectDocuments(c *gin.Context) {
	if err := r.projects.AssertProjectAccess(c.GetString("user_id"), c.Param("id")); err != nil {
		fail(c, err)
		return
	}
	documents, err := r.projects.Documents(c.Param("id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"documents": documents})
}

func (r *router) downloadDocument(c *gin.Context) {
	var document models.ProjectDocument
	if err := r.db.Where("id = ?", c.Param("id")).First(&document).Error; err != nil {
		fail(c, mrv.ErrNotFound)
		return
	}
	if err := r.projects.AssertProjectAccess(c.GetString("user_id"), document.ProjectID); err != nil {
		fail(c, err)
		return
	}
	body, size, err := r.evidence.Open(document.StoredURI)
	if err != nil {
		fail(c, err)
		return
	}
	defer body.Close()
	c.Header("Content-Disposition", contentDisposition(document.Name))
	c.DataFromReader(http.StatusOK, size, "application/octet-stream", body, map[string]string{
		"X-Content-Sha256": document.SHA256,
	})
}

func (r *router) listings(c *gin.Context) {
	vintage := 0
	if raw := strings.TrimSpace(c.Query("vintage")); raw != "" {
		if parsed, err := strconv.Atoi(raw); err == nil {
			vintage = parsed
		}
	}
	listings, err := r.market.FilteredListings(market.ListingFilter{
		ProjectID:   c.Query("projectId"),
		ProductType: c.Query("productType"),
		Vintage:     vintage,
		Search:      c.Query("search"),
		MinPrice:    c.Query("minPrice"),
		MaxPrice:    c.Query("maxPrice"),
	})
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"listings": listings})
}

func (r *router) projectCreditBatches(c *gin.Context) {
	items, err := r.market.ProjectCreditBatches(c.GetString("user_id"), c.Param("id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"batches": items})
}

func (r *router) createCreditBatch(c *gin.Context) {
	var input market.CreateBatchInput
	if !httpx.BindJSON(c, &input) {
		return
	}
	batch, err := r.market.CreateCreditBatch(c.GetString("user_id"), c.Param("id"), input)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusCreated, batch)
}

func (r *router) projectListings(c *gin.Context) {
	items, err := r.market.ProjectListings(c.GetString("user_id"), c.Param("id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"listings": items})
}

func (r *router) createListing(c *gin.Context) {
	var input market.CreateListingInput
	if !httpx.BindJSON(c, &input) {
		return
	}
	listing, err := r.market.CreateListing(c.GetString("user_id"), input)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusCreated, listing)
}

func (r *router) updateListing(c *gin.Context) {
	var input market.UpdateListingInput
	if !httpx.BindJSON(c, &input) {
		return
	}
	isAdmin := c.GetString("user_role") == models.RoleAdmin
	listing, err := r.market.UpdateListing(c.GetString("user_id"), c.Param("id"), isAdmin, input)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, listing)
}

func (r *router) holdings(c *gin.Context) {
	items, err := r.market.Holdings(c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"holdings": items})
}

func (r *router) orders(c *gin.Context) {
	items, err := r.market.Orders(c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"orders": items})
}

func (r *router) transfer(c *gin.Context) {
	var input market.TransferInput
	if !httpx.BindJSON(c, &input) {
		return
	}
	result, err := r.market.Transfer(c.Request.Context(), c.GetString("user_id"), c.Param("id"), input)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, result)
}

func (r *router) uploadBatchCertificate(c *gin.Context) {
	file, header, err := c.Request.FormFile("file")
	if err != nil {
		httpx.Error(c, http.StatusBadRequest, "missing_file", "A certificate file is required.")
		return
	}
	defer file.Close()
	isAdmin := c.GetString("user_role") == models.RoleAdmin
	mimeType := header.Header.Get("Content-Type")
	batch, err := r.market.AttachBatchCertificate(c.GetString("user_id"), c.Param("id"), isAdmin, header.Filename, mimeType, file)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, batch)
}

func (r *router) downloadBatchCertificate(c *gin.Context) {
	isAdmin := c.GetString("user_role") == models.RoleAdmin
	reader, size, batch, err := r.market.OpenBatchCertificate(c.GetString("user_id"), c.Param("id"), isAdmin)
	if err != nil {
		fail(c, err)
		return
	}
	defer reader.Close()
	mime := batch.CertificateMIME
	if mime == "" {
		mime = "application/pdf"
	}
	c.Header("Content-Disposition", contentDisposition(batch.CertificateName))
	c.DataFromReader(http.StatusOK, size, mime, reader, map[string]string{
		"X-Content-Sha256": batch.CertificateSHA256,
	})
}

func (r *router) forwardOrders(c *gin.Context) {
	items, err := r.market.ListForwardOrders(c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"orders": items})
}

func (r *router) createForwardOrder(c *gin.Context) {
	var input market.ForwardOrderInput
	if !httpx.BindJSON(c, &input) {
		return
	}
	order, err := r.market.CreateForwardOrder(c.Request.Context(), c.GetString("user_id"), input)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusCreated, order)
}

func (r *router) cancelForwardOrder(c *gin.Context) {
	order, err := r.market.CancelForwardOrder(c.GetString("user_id"), c.Param("id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, order)
}

func (r *router) projectForwardOrders(c *gin.Context) {
	items, err := r.market.ListProjectForwardOrders(c.GetString("user_id"), c.Param("id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"orders": items})
}

func (r *router) fulfillForwardOrder(c *gin.Context) {
	isAdmin := c.GetString("user_role") == models.RoleAdmin
	order, err := r.market.FulfillForwardOrder(c.GetString("user_id"), c.Param("id"), isAdmin)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, order)
}

func (r *router) myResaleListings(c *gin.Context) {
	items, err := r.market.ListMyResaleListings(c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"resales": items})
}

func (r *router) resaleListings(c *gin.Context) {
	items, err := r.market.ListResaleListings()
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"resales": items})
}

func (r *router) createResaleListing(c *gin.Context) {
	var input market.CreateResaleInput
	if !httpx.BindJSON(c, &input) {
		return
	}
	item, err := r.market.CreateResaleListing(c.GetString("user_id"), input)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusCreated, item)
}

func (r *router) updateResaleListing(c *gin.Context) {
	var body struct {
		Status string `json:"status"`
	}
	if !httpx.BindJSON(c, &body) {
		return
	}
	isAdmin := c.GetString("user_role") == models.RoleAdmin
	item, err := r.market.UpdateResaleListing(c.GetString("user_id"), c.Param("id"), isAdmin, body.Status)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, item)
}

func (r *router) purchaseResaleListing(c *gin.Context) {
	var input market.ResalePurchaseInput
	if !httpx.BindJSON(c, &input) {
		return
	}
	result, err := r.market.PurchaseResaleListing(c.Request.Context(), c.GetString("user_id"), c.Param("id"), input)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, result)
}

func (r *router) purchaseReceipt(c *gin.Context) {
	isAdmin := c.GetString("user_role") == models.RoleAdmin
	receipt, err := r.market.BuildPurchaseReceipt(c.GetString("user_id"), c.Param("id"), isAdmin)
	if err != nil {
		fail(c, err)
		return
	}
	if strings.EqualFold(c.Query("format"), "pdf") {
		pdfBytes, pdfErr := market.RenderReceiptPDF(receipt)
		if pdfErr != nil {
			fail(c, pdfErr)
			return
		}
		c.Header("Content-Disposition", contentDisposition("receipt-"+receipt.PurchaseID+".pdf"))
		c.Data(http.StatusOK, "application/pdf", pdfBytes)
		return
	}
	c.JSON(http.StatusOK, receipt)
}

func (r *router) purchase(c *gin.Context) {
	var input market.PurchaseInput
	if !httpx.BindJSON(c, &input) {
		return
	}
	result, err := r.market.Purchase(c.Request.Context(), c.GetString("user_id"), input)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, result)
}

func (r *router) retire(c *gin.Context) {
	var input market.RetirementInput
	if !httpx.BindJSON(c, &input) {
		return
	}
	result, err := r.market.Retire(c.Request.Context(), c.GetString("user_id"), c.Param("id"), input)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, result)
}

func (r *router) generateProof(c *gin.Context) {
	var request struct {
		Format         string `json:"format"`
		IdempotencyKey string `json:"idempotencyKey"`
	}
	if !httpx.BindJSON(c, &request) {
		return
	}
	if request.Format != "" && !isProofFormat(request.Format) {
		httpx.Error(c, http.StatusUnprocessableEntity, "invalid_format", "Proofs render as pdf, json, or zip.")
		return
	}
	if request.IdempotencyKey == "" {
		httpx.Error(c, http.StatusUnprocessableEntity, "idempotency_key_required", "A proof request needs an idempotency key.")
		return
	}
	view, err := r.proof.Generate(c.Request.Context(), c.Param("id"), c.GetString("user_id"), request.IdempotencyKey)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusCreated, view)
}

func (r *router) listProofs(c *gin.Context) {
	views, err := r.proof.ForAchievement(c.Param("id"), c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"proofs": views})
}

func (r *router) downloadProof(c *gin.Context) {
	format := c.Query("format")
	if !isProofFormat(format) {
		httpx.Error(c, http.StatusUnprocessableEntity, "invalid_format", "Proofs render as pdf, json, or zip.")
		return
	}
	name, mediaType, body, err := r.proof.DownloadFor(c.Param("id"), format, c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.Header("Content-Disposition", contentDisposition(name))
	c.Data(http.StatusOK, mediaType, body)
}

func (r *router) publicProof(c *gin.Context) {
	view, verification, err := r.proof.GetPublic(c.Request.Context(), c.Param("id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{
		"proof": view, "verification": verification, "url": r.proof.PublicURL(c.Param("id")),
	})
}

func (r *router) verifyProof(c *gin.Context) {
	result, err := r.proof.Verify(c.Request.Context(), c.Param("id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, result)
}

func (r *router) identityProfile(c *gin.Context) {
	profile, err := r.profile(c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, profile)
}

func (r *router) retryIdentity(c *gin.Context) {
	userID := c.GetString("user_id")
	provision, err := r.identities.EnsureProvision(c.Request.Context(), userID)
	if err != nil && provision.State == "" {
		fail(c, err)
		return
	}
	profile, profileErr := r.profile(userID)
	if profileErr != nil {
		fail(c, profileErr)
		return
	}
	if provision.State != models.IdentityActive {
		c.JSON(http.StatusAccepted, profile)
		return
	}
	c.JSON(http.StatusOK, profile)
}

func (r *router) linkedPlatforms(c *gin.Context) {
	links, err := r.links.Links(c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"links": platforms(links)})
}

// fail maps domain errors onto the HTTP envelope. Anything unclassified loses its
// message so an internal failure can never leak through a response body.
func (r *router) projectSatellitePasses(c *gin.Context) {
	mission := c.Query("mission")
	from, _ := time.Parse(time.RFC3339, c.Query("from"))
	if from.IsZero() {
		from = time.Now().UTC().Add(-24 * time.Hour)
	}
	to, _ := time.Parse(time.RFC3339, c.Query("to"))
	if to.IsZero() {
		to = time.Now().UTC().Add(14 * 24 * time.Hour)
	}
	if err := r.projects.AssertProjectAccess(c.GetString("user_id"), c.Param("id")); err != nil {
		fail(c, err)
		return
	}
	passes, err := r.satellite.PredictPasses(c.Param("id"), mission, from, to)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": passes})
}

func (r *router) projectSatelliteLatest(c *gin.Context) {
	mission := c.Query("mission")
	if err := r.projects.AssertProjectAccess(c.GetString("user_id"), c.Param("id")); err != nil {
		fail(c, err)
		return
	}
	pass, ok, err := r.satellite.LatestPass(c.Param("id"), mission)
	if err != nil {
		fail(c, err)
		return
	}
	if !ok {
		c.JSON(http.StatusOK, gin.H{"pass": nil})
		return
	}
	c.JSON(http.StatusOK, gin.H{"pass": pass})
}

func (r *router) projectWeather(c *gin.Context) {
	c.JSON(http.StatusOK, gin.H{
		"source": "sandbox", "temperatureC": 27.4, "humidityPct": 72,
		"windKph": 12.5, "note": "Sandbox weather; not a live forecast.",
	})
}

func (r *router) projectSalinity(c *gin.Context) {
	c.JSON(http.StatusOK, gin.H{
		"source": "sandbox", "salinityPpt": 34.2,
		"note": "Sandbox salinity; not a live measurement.",
	})
}

func (r *router) listActivities(c *gin.Context) {
	if err := r.projects.AssertProjectAccess(c.GetString("user_id"), c.Param("id")); err != nil {
		fail(c, err)
		return
	}
	items, err := r.projects.ActivitiesForUser(c.GetString("user_id"), c.Param("id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) projectSatelliteChange(c *gin.Context) {
	if err := r.projects.AssertProjectAccess(c.GetString("user_id"), c.Param("id")); err != nil {
		fail(c, err)
		return
	}
	view, err := r.satellite.ProjectChange(c.Param("id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, view)
}

func (r *router) projectSatelliteRefresh(c *gin.Context) {
	projectID := c.Param("id")
	if err := r.projects.AssertProjectAccess(c.GetString("user_id"), projectID); err != nil {
		fail(c, err)
		return
	}
	if err := r.projects.AssertProjectManager(c.GetString("user_id"), projectID); err != nil {
		fail(c, err)
		return
	}
	var body struct {
		Reason string `json:"reason"`
	}
	// Reason is optional: an empty body is accepted and keeps the body at its zero
	// value. A malformed body is still refused so the client sees a real error.
	if err := c.ShouldBindJSON(&body); err != nil && !errors.Is(err, io.EOF) {
		fail(c, domain.Invalid("the request body is invalid"))
		return
	}
	body.Reason = strings.TrimSpace(body.Reason)
	if len(body.Reason) > 200 {
		body.Reason = body.Reason[:200]
	}
	view, queued, err := r.satellite.QueueRefresh(projectID, c.GetString("user_id"), body.Reason)
	if err != nil {
		fail(c, err)
		return
	}
	if queued {
		c.JSON(http.StatusAccepted, view)
		return
	}
	c.JSON(http.StatusConflict, view)
}

func (r *router) projectSatelliteRefreshStatus(c *gin.Context) {
	if err := r.projects.AssertProjectAccess(c.GetString("user_id"), c.Param("id")); err != nil {
		fail(c, err)
		return
	}
	view, err := r.satellite.RefreshJob(c.Param("id"), c.Param("jobId"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, view)
}

// projectSatelliteOverlay returns the addressing the map needs plus the
// provenance the label needs. A sandbox or unavailable summary keeps the same
// envelope so the client never branches on structure; only tileBaseUrl and the
// scene id disappear when there are no pixels to paint.
func (r *router) projectSatelliteOverlay(c *gin.Context) {
	if err := r.projects.AssertProjectAccess(c.GetString("user_id"), c.Param("id")); err != nil {
		fail(c, err)
		return
	}
	view, err := r.satellite.ProjectOverlay(c.Param("id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, view)
}

// projectSatelliteTile is the authenticated proxy. A scene mismatch or a zoom
// outside the summary's range is answered 410 so the client re-requests the
// overlay rather than painting a gap. The scene is required in the query string
// rather than inferred from the path, so a stale link cannot be served pixels
// from a scene the client was never told about.
func (r *router) projectSatelliteTile(c *gin.Context) {
	projectID := c.Param("id")
	if err := r.projects.AssertProjectAccess(c.GetString("user_id"), projectID); err != nil {
		fail(c, err)
		return
	}
	scene := c.Query("scene")
	layer := c.Query("layer")
	if scene == "" || layer != "ndvi" {
		fail(c, domain.Invalid("scene and layer=ndvi are required"))
		return
	}
	z, errZ := strconv.Atoi(c.Param("z"))
	x, errX := strconv.Atoi(c.Param("x"))
	// The slippy-map convention puts ".png" on the URL. Gin's wildcard captures
	// the whole final segment, so strip the suffix before parsing the integer.
	yParam := strings.TrimSuffix(c.Param("y"), ".png")
	y, errY := strconv.Atoi(yParam)
	if errZ != nil || errX != nil || errY != nil {
		fail(c, domain.Invalid("tile coordinates must be integers"))
		return
	}
	// The guard rails come from the slippy-map grid itself. Below 8 there is
	// nothing project-sized to see; above 16 a single project's tiles could be
	// walked as a global dump, so both ends are refused before the store is
	// consulted.
	if z < 8 || z > 16 || x < 0 || y < 0 || x >= 1<<z || y >= 1<<z {
		fail(c, domain.Invalid("tile zoom must be between 8 and 16 with coordinates inside its grid"))
		return
	}
	tile, err := r.satellite.ReadTile(projectID, scene, z, x, y)
	if err != nil {
		if errors.Is(err, satellite.ErrSceneSuperseded) || errors.Is(err, satellite.ErrTileNotFound) {
			c.Header("Cache-Control", "no-store")
		}
		fail(c, err)
		return
	}
	c.Header("Cache-Control", "private, max-age=3600")
	c.Header("ETag", tile.ETag)
	c.Data(http.StatusOK, "image/png", tile.PNG)
}

// adminSatelliteHealth is the operator's view of the imagery path. It mirrors
// router.go's /health shape but carries the project data /health is forbidden
// to name: which discovery sources answered, whether the tile store is
// reachable, how the cache is faring, and whether jobs are stuck.
func (r *router) adminSatelliteHealth(c *gin.Context) {
	provider := r.satellite.Provider()
	stats := r.satellite.TileCache().Stats()
	jobs, err := r.satellite.HealthJobs()
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{
		"status":             "ok",
		"provider":           provider.Name(),
		"adapterMode":        r.satellite.Mode(),
		"tileStoreAvailable": r.satellite.TileCache().Available(),
		"tileCache":          stats,
		"queuedJobs":         jobs.Queued,
		"runningJobs":        jobs.Running,
		"stuckJobs":          jobs.Stuck,
		"failedJobsLastDay":  jobs.FailedLastDay,
	})
}

func (r *router) listMonitors(c *gin.Context) {
	items, err := r.projects.Monitors()
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func (r *router) updatePlot(c *gin.Context) {
	var input mrv.PlotPatch
	if !httpx.BindJSON(c, &input) {
		return
	}
	plot, err := r.projects.UpdatePlot(c.Param("id"), c.Param("plotId"), c.GetString("user_id"), input)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{
		"id": plot.ID, "projectId": plot.ProjectID, "siteId": plot.SiteID, "code": plot.Code,
		"latitude": plot.Latitude, "longitude": plot.Longitude, "areaHectares": plot.AreaHectares,
		"assignedMonitorId": plot.AssignedMonitorID, "boundary": plot.Boundary, "gpsAccuracyM": plot.GpsAccuracyM,
	})
}

func (r *router) deletePlot(c *gin.Context) {
	if err := r.projects.DeletePlot(c.Param("id"), c.Param("plotId"), c.GetString("user_id")); err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"deleted": true, "id": c.Param("plotId")})
}

// updateProject edits the manager-editable basics and outline of a project.
func (r *router) updateProject(c *gin.Context) {
	var input mrv.ProjectUpdateInput
	if !httpx.BindJSON(c, &input) {
		return
	}
	project, err := r.projects.UpdateProject(c.Param("id"), c.GetString("user_id"), input)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, project)
}

func (r *router) archiveProject(c *gin.Context) {
	project, err := r.projects.ArchiveProject(c.Param("id"), c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"id": project.ID, "status": project.Status})
}

func (r *router) unarchiveProject(c *gin.Context) {
	project, err := r.projects.UnarchiveProject(c.Param("id"), c.GetString("user_id"))
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"id": project.ID, "status": project.Status})
}

// updateActivityTitle renames an activity. An empty title is a valid name-clearing,
// but a request that omits the field altogether is refused so the intent stays explicit.
func (r *router) updateActivityTitle(c *gin.Context) {
	var body struct {
		Title *string `json:"title"`
	}
	if !httpx.BindJSON(c, &body) {
		return
	}
	if body.Title == nil {
		fail(c, domain.Invalid("title is required"))
		return
	}
	activity, err := r.projects.UpdateActivityTitle(c.Param("id"), c.GetString("user_id"), *body.Title)
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"id": activity.ID, "title": activity.Title})
}

func fail(c *gin.Context, err error) {
	if err == nil {
		return
	}
	// A domain error was written for the client, so its own wording and code ship.
	var rejection *domain.Error
	if errors.As(err, &rejection) {
		httpx.Error(c, rejection.Kind.Status, rejection.Code, rejection.Message)
		return
	}
	status, code := classify(err)
	if status == 0 {
		// Nothing mapped this to a client-facing status, so it is a server fault: log it before masking it.
		slog.Error("unmapped request error", "error", err, "method", c.Request.Method, "path", c.Request.URL.Path)
		httpx.Error(c, http.StatusInternalServerError, "internal_error", "The request could not be completed.")
		return
	}
	httpx.Error(c, status, code, publicMessage(err))
}

func (r *router) methodologies(c *gin.Context) {
	items, err := r.projects.Methodologies()
	if err != nil {
		fail(c, err)
		return
	}
	c.JSON(http.StatusOK, gin.H{"items": items})
}

func classify(err error) (int, string) {
	switch {
	case errors.Is(err, gorm.ErrRecordNotFound), errors.Is(err, mrv.ErrNotFound),
		errors.Is(err, market.ErrNotFound), errors.Is(err, proof.ErrNotFound),
		errors.Is(err, provenance.ErrNotFound):
		return http.StatusNotFound, "not_found"
	case errors.Is(err, auth.ErrStepUpRequired):
		return http.StatusForbidden, "step_up_required"
	case errors.Is(err, identity.ErrProvisioning):
		return http.StatusForbidden, "identity_not_active"
	case errors.Is(err, auth.ErrInvalidCredentials):
		return http.StatusUnauthorized, "invalid_credentials"
	case errors.Is(err, mrv.ErrForbidden), errors.Is(err, market.ErrForbidden), errors.Is(err, proof.ErrForbidden):
		return http.StatusForbidden, "forbidden"
	case errors.Is(err, mrv.ErrConflict):
		return http.StatusConflict, "sync_conflict"
	case errors.Is(err, proof.ErrNotPublishable):
		return http.StatusConflict, "nothing_to_prove"
	case errors.Is(err, evidence.ErrTooLarge):
		return http.StatusRequestEntityTooLarge, "evidence_too_large"
	case errors.Is(err, evidence.ErrHashMismatch), errors.Is(err, evidence.ErrInvalidDigest),
		errors.Is(err, mrv.ErrInvalidRecord), errors.Is(err, market.ErrValidation):
		return http.StatusUnprocessableEntity, "invalid_resource"
	case errors.Is(err, evidence.ErrUnknownFile):
		return http.StatusNotFound, "evidence_unavailable"
	case errors.Is(err, market.ErrUnavailable), errors.Is(err, provenance.ErrNotRetryable):
		return http.StatusServiceUnavailable, "adapter_unavailable"
	case errors.Is(err, satellite.ErrSummaryMissing):
		return http.StatusNotFound, "satellite_summary_missing"
	case errors.Is(err, satellite.ErrProviderFailed):
		return http.StatusBadGateway, "satellite_provider_failed"
	case errors.Is(err, satellite.ErrSceneSuperseded), errors.Is(err, satellite.ErrTileNotFound):
		return http.StatusGone, "satellite_scene_superseded"
	default:
		return 0, ""
	}
}

// publicMessage keeps a domain error's own wording when the service wrote it for a
// client; anything else is replaced by a stable sentence.
func publicMessage(err error) string {
	message := strings.TrimSpace(err.Error())
	if message == "" || len(message) > 400 || strings.Contains(message, "\n") {
		return "The request could not be completed."
	}
	for _, internal := range []string{"gorm", "sql:", "driver:", "pq:", "context canceled", "runtime error"} {
		if strings.Contains(strings.ToLower(message), internal) {
			return "The request could not be completed."
		}
	}
	return message
}

func contentDisposition(name string) string {
	cleaned := strings.Map(func(symbol rune) rune {
		if unicode.IsLetter(symbol) || unicode.IsDigit(symbol) || symbol == '.' || symbol == '-' || symbol == '_' {
			return symbol
		}
		return '_'
	}, name)
	if cleaned == "" {
		cleaned = "download"
	}
	return "attachment; filename=\"" + cleaned + "\""
}

func isProofFormat(format string) bool {
	switch format {
	case "pdf", "json", "zip":
		return true
	default:
		return false
	}
}
