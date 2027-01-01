// Package exports turns admin export requests into downloadable CSV artefacts.
//
// Export jobs have existed since migration 000004 but nothing consumed them: a job
// was written with status "requested" and stayed there forever. This package claims
// queued jobs, runs the read-only projections below, and writes the result under the
// exports root with a bounded lifetime.
package exports

import (
	"context"
	"database/sql"
	"encoding/csv"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
	"gorm.io/gorm"
)

// MaxRows bounds one artefact. An unbounded export of monitoring_records would be
// written to the same disk that holds evidence, and the admin console has no use for
// more than a few tens of thousands of rows; RowCount records what was actually
// written. A capped job and an exact-boundary register share the same RowCount.
const MaxRows = 50000

const (
	pollInterval = 30 * time.Second
	// defaultTTL is how long a ready artefact stays downloadable. Exports contain
	// PII (buyer emails, phone numbers), so they are not permanent records.
	defaultTTL = 24 * time.Hour
	// stuckAfter is how long a job may sit in "running" before a later pass treats it
	// as abandoned by a dead process.
	stuckAfter = 15 * time.Minute
	filePerm   = 0o600
	dirPerm    = 0o700
)

var ErrUnknownKind = errors.New("unknown export kind")
var ErrNotReady = errors.New("export artefact is not available")

// Filters narrows a projection. Only fields present in the request are applied;
// unknown keys in the stored JSON are ignored rather than passed through, so a
// crafted filters blob cannot inject SQL.
type Filters struct {
	ProjectID string
	From      time.Time
	To        time.Time
}

type projection struct {
	// stmt is read-only SQL with ? placeholders, portable across sqlite and Postgres.
	stmt string
	// scope is the SQL fragment that receives the project filter, empty when the kind
	// has no project dimension.
	scope string
	// timeColumn is the SQL fragment that receives the date range.
	timeColumn string
}

var projections = map[string]projection{
	"activities": {
		stmt: `SELECT a.id, p.name AS project_name, pl.code AS plot_code, a.title,
			a.activity_type, a.status,
			a.reporting_period_start, a.reporting_period_end, a.methodology_version,
			u.display_name AS manager_name, pe.network AS anchor_network,
			pe.status AS anchor_status, pe.transaction_ref AS anchor_transaction_ref,
			a.created_at
		FROM conservation_activities a
		LEFT JOIN conservation_projects p ON p.id = a.project_id
		LEFT JOIN plots pl ON pl.id = a.plot_id
		LEFT JOIN users u ON u.id = a.manager_id
		LEFT JOIN provenance_events pe ON pe.id = (
			SELECT pe2.id FROM provenance_events pe2
			WHERE pe2.activity_id = a.id
			ORDER BY pe2.created_at DESC, pe2.version DESC LIMIT 1
		)`,
		scope:      "a.project_id",
		timeColumn: "a.created_at",
	},
	"monitoring": {
		stmt: `SELECT mr.id, p.name AS project_name, pl.code AS plot_code,
			mr.device_timestamp, mr.server_receipt_time,
			mr.latitude, mr.longitude, mr.gps_accuracy_meters, mr.coordinate_source,
			mr.planted_count, mr.alive_count, mr.average_height_metres, mr.observations,
			mr.methodology_version, mr.sync_status, mr.content_commitment,
			mr.attestation_hash
		FROM monitoring_records mr
		JOIN conservation_activities a ON a.id = mr.activity_id
		JOIN conservation_projects p ON p.id = a.project_id
		JOIN plots pl ON pl.id = a.plot_id`,
		scope:      "a.project_id",
		timeColumn: "mr.device_timestamp",
	},
	"credits": {
		stmt: `SELECT cb.id, p.name AS project_name, cb.registry_name, cb.registry_issuance_id, cb.vintage,
			cb.serial_start, cb.serial_end, cb.quantity, cb.available_quantity,
			cb.status, cb.adapter_mode, cb.chain_tx_ref, cb.reconciled_at, cb.created_at
		FROM credit_batches cb
		JOIN conservation_projects p ON p.id = cb.project_id`,
		scope:      "cb.project_id",
		timeColumn: "cb.created_at",
	},
	"purchases": {
		stmt: `SELECT pu.id, pu.payment_reference, pu.status, pu.payment_mode,
			pu.quantity, pu.gross_amount, pu.currency, buyer.email AS buyer_email,
			cb.serial_start AS batch_serial_start, cb.vintage AS batch_vintage,
			p.name AS project_name, pu.created_at
		FROM purchases pu
		LEFT JOIN users buyer ON buyer.id = pu.buyer_id
		LEFT JOIN credit_batches cb ON cb.id = pu.batch_id
		LEFT JOIN conservation_projects p ON p.id = cb.project_id`,
		scope:      "cb.project_id",
		timeColumn: "pu.created_at",
	},
	"disputes": {
		stmt: `SELECT d.id, p.name AS project_name, pl.code AS plot_code, a.title AS activity_title,
			d.status, d.reason, d.created_at, d.resolved_at
		FROM disputes d
		JOIN conservation_activities a ON a.id = d.activity_id
		LEFT JOIN plots pl ON pl.id = a.plot_id
		LEFT JOIN conservation_projects p ON p.id = a.project_id`,
		scope:      "a.project_id",
		timeColumn: "d.created_at",
	},
	// The roster is the one kind with no project dimension. It carries emails and
	// phone numbers, which is why the create route requires step-up on top of the
	// admin role.
	"users": {
		stmt:       `SELECT id, email, display_name, phone, role, status, county, region, created_at FROM users`,
		timeColumn: "created_at",
	},
}

// Kinds returns the supported export kinds in a stable order, for the create-route
// validation and for whatever admin UI offers the choice.
func Kinds() []string {
	kinds := make([]string, 0, len(projections))
	for kind := range projections {
		kinds = append(kinds, kind)
	}
	sort.Strings(kinds)
	return kinds
}

func IsKnownKind(kind string) bool {
	_, ok := projections[kind]
	return ok
}

// Service renders export jobs into CSV files under root.
type Service struct {
	db   *gorm.DB
	root string
	ttl  time.Duration
	now  func() time.Time
}

// NewService resolves root to an absolute path and creates it, so a misconfigured
// EXPORTS_ROOT fails at startup rather than on the first render.
func NewService(db *gorm.DB, root string) (*Service, error) {
	if root == "" {
		root = "data/exports"
	}
	absolute, err := filepath.Abs(root)
	if err != nil {
		return nil, err
	}
	if err := os.MkdirAll(absolute, dirPerm); err != nil {
		return nil, fmt.Errorf("create exports root: %w", err)
	}
	return &Service{db: db, root: absolute, ttl: defaultTTL, now: func() time.Time { return time.Now().UTC() }}, nil
}

// RunLoop drains the queue until ctx is cancelled. One pass runs immediately so jobs
// requested before a restart are not left waiting for the first tick.
func (s *Service) RunLoop(ctx context.Context) {
	ticker := time.NewTicker(pollInterval)
	defer ticker.Stop()
	for {
		if _, err := s.ProcessOnce(ctx); err != nil && ctx.Err() == nil {
			slog.Error("export pass failed", "error", err)
		}
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
		}
	}
}

// ProcessOnce reaps abandoned jobs, renders whatever is queued, then drops artefacts
// whose download window has closed. It returns how many artefacts were written.
func (s *Service) ProcessOnce(ctx context.Context) (int, error) {
	if err := s.reapStuck(); err != nil {
		return 0, err
	}
	written, err := s.drain(ctx)
	if err != nil {
		return written, err
	}
	if err := s.cleanupExpired(); err != nil {
		return written, err
	}
	return written, nil
}

func (s *Service) reapStuck() error {
	cutoff := s.now().Add(-stuckAfter)
	res := s.db.Model(&models.ExportJob{}).
		Where("status = ? AND created_at < ?", "running", cutoff).
		Updates(map[string]any{"status": "failed", "last_error": "worker stopped before the artefact was written"})
	return res.Error
}

func (s *Service) drain(ctx context.Context) (int, error) {
	var ids []string
	if err := s.db.Model(&models.ExportJob{}).
		Where("status = ?", "requested").
		Order("created_at asc").Limit(5).
		Pluck("id", &ids).Error; err != nil {
		return 0, err
	}
	written := 0
	for _, id := range ids {
		if ctx.Err() != nil {
			return written, ctx.Err()
		}
		// The conditional update is the claim: a second worker taking the same row
		// gets 0 rows affected and moves on.
		res := s.db.Model(&models.ExportJob{}).
			Where("id = ? AND status = ?", id, "requested").
			Update("status", "running")
		if res.Error != nil {
			return written, res.Error
		}
		if res.RowsAffected == 0 {
			continue
		}
		var job models.ExportJob
		if err := s.db.First(&job, "id = ?", id).Error; err != nil {
			return written, err
		}
		if _, err := s.Build(&job); err != nil {
			s.fail(&job, err)
			continue
		}
		written++
	}
	return written, nil
}

// Build renders one claimed job. It is separated from the queue loop so a test or an
// operator can re-render a known job without racing another worker.
func (s *Service) Build(job *models.ExportJob) (string, error) {
	proj, ok := projections[job.Kind]
	if !ok {
		return "", fmt.Errorf("%w: %q", ErrUnknownKind, job.Kind)
	}
	filters, err := parseFilters(job.Filters)
	if err != nil {
		return "", err
	}
	stmt, args := withFilters(proj, filters)
	rows, err := s.db.Raw(stmt, args...).Rows()
	if err != nil {
		return "", err
	}
	defer rows.Close()

	name := job.Kind + "-" + job.ID + ".csv"
	tmp := filepath.Join(s.root, "."+name+".tmp")
	f, err := os.OpenFile(tmp, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, filePerm)
	if err != nil {
		return "", err
	}
	count, writeErr := writeCSV(rows, f)
	closeErr := f.Close()
	if writeErr != nil || closeErr != nil {
		_ = os.Remove(tmp)
		return "", errors.Join(writeErr, closeErr)
	}
	final := filepath.Join(s.root, name)
	if err := os.Rename(tmp, final); err != nil {
		_ = os.Remove(tmp)
		return "", err
	}
	now := s.now()
	completed := now
	expires := now.Add(s.ttl)
	res := s.db.Model(&models.ExportJob{}).Where("id = ? AND status = ?", job.ID, "running").
		Updates(map[string]any{
			"status": "ready", "file_ref": name, "row_count": count,
			"expires_at": expires, "completed_at": completed, "last_error": "",
		})
	if res.Error != nil {
		_ = os.Remove(final)
		return "", res.Error
	}
	job.Status = "ready"
	job.FileRef = name
	job.RowCount = count
	job.ExpiresAt = &expires
	job.CompletedAt = &completed
	return final, nil
}

func (s *Service) fail(job *models.ExportJob, cause error) {
	slog.Warn("export job failed", "job", job.ID, "kind", job.Kind, "error", cause)
	now := s.now()
	_ = s.db.Model(&models.ExportJob{}).Where("id = ?", job.ID).
		Updates(map[string]any{"status": "failed", "completed_at": now, "last_error": cause.Error()})
}

// Artifact resolves a ready job to its file, refusing anything the download window
// has closed over. FileRef is a stored value, not user input, but it is still checked
// to be a bare basename so a hand-edited row cannot point outside the root.
func (s *Service) Artifact(jobID string) (path string, filename string, rows int, err error) {
	var job models.ExportJob
	if err := s.db.First(&job, "id = ?", jobID).Error; err != nil {
		return "", "", 0, ErrNotReady
	}
	if job.Status != "ready" || job.FileRef == "" {
		return "", "", 0, fmt.Errorf("%w: status %q", ErrNotReady, job.Status)
	}
	if job.ExpiresAt != nil && !s.now().Before(*job.ExpiresAt) {
		return "", "", 0, errors.New("export has expired")
	}
	resolved := filepath.Join(s.root, filepath.Base(job.FileRef))
	if filepath.Dir(resolved) != filepath.Clean(s.root) {
		return "", "", 0, fmt.Errorf("%w: unsafe file reference", ErrNotReady)
	}
	info, statErr := os.Stat(resolved)
	if statErr != nil || info.IsDir() {
		return "", "", 0, ErrNotReady
	}
	return resolved, job.FileRef, job.RowCount, nil
}

// Delete removes artefacts whose window has closed and marks the job expired, so a
// finished export does not linger on disk holding member emails.
func (s *Service) cleanupExpired() error {
	cutoff := s.now()
	var jobs []models.ExportJob
	if err := s.db.Where("status = ? AND expires_at IS NOT NULL AND expires_at < ?", "ready", cutoff).
		Find(&jobs).Error; err != nil {
		return err
	}
	for _, job := range jobs {
		if job.FileRef != "" {
			if err := os.Remove(filepath.Join(s.root, filepath.Base(job.FileRef))); err != nil && !errors.Is(err, os.ErrNotExist) {
				slog.Warn("expired export could not be removed", "file", job.FileRef, "error", err)
			}
		}
		if err := s.db.Model(&models.ExportJob{}).Where("id = ?", job.ID).
			Update("status", "expired").Error; err != nil {
			return err
		}
	}
	return nil
}

func parseFilters(raw []byte) (Filters, error) {
	if len(raw) == 0 {
		return Filters{}, nil
	}
	var body struct {
		ProjectID string `json:"projectId"`
		From      string `json:"from"`
		To        string `json:"to"`
	}
	if err := json.Unmarshal(raw, &body); err != nil {
		return Filters{}, fmt.Errorf("filters: %w", err)
	}
	out := Filters{}
	if body.ProjectID != "" {
		parsed, err := uuid.Parse(body.ProjectID)
		if err != nil {
			return Filters{}, fmt.Errorf("filters: projectId is not a uuid")
		}
		out.ProjectID = parsed.String()
	}
	var err error
	if out.From, err = parseDate(body.From); err != nil {
		return Filters{}, err
	}
	if out.To, err = parseDate(body.To); err != nil {
		return Filters{}, err
	}
	return out, nil
}

func parseDate(value string) (time.Time, error) {
	if value == "" {
		return time.Time{}, nil
	}
	for _, layout := range []string{time.RFC3339, "2006-01-02"} {
		if parsed, err := time.Parse(layout, value); err == nil {
			return parsed.UTC(), nil
		}
	}
	return time.Time{}, fmt.Errorf("filters: unparseable date %q", value)
}

// withFilters appends the WHERE clauses and returns positional arguments; values are
// never concatenated into the statement.
func withFilters(proj projection, f Filters) (string, []any) {
	// The clauses reuse the projection's own table aliases; values are bound as
	// parameters and the column fragments are constants from the map above.
	stmt := proj.stmt
	args := []any{}
	clauses := []string{}
	if proj.scope != "" && f.ProjectID != "" {
		clauses = append(clauses, proj.scope+" = ?")
		args = append(args, f.ProjectID)
	}
	if proj.timeColumn != "" && !f.From.IsZero() {
		clauses = append(clauses, proj.timeColumn+" >= ?")
		args = append(args, f.From)
	}
	if proj.timeColumn != "" && !f.To.IsZero() {
		clauses = append(clauses, proj.timeColumn+" <= ?")
		args = append(args, f.To)
	}
	if len(clauses) > 0 {
		stmt += " WHERE " + strings.Join(clauses, " AND ")
	}
	if proj.timeColumn != "" {
		// Newest first: an admin who only opens the head of a large CSV is almost
		// always looking for what just happened.
		stmt += " ORDER BY " + proj.timeColumn + " DESC"
	}
	return stmt, args
}

func writeCSV(rows *sql.Rows, w io.Writer) (int, error) {
	cols, err := rows.Columns()
	if err != nil {
		return 0, err
	}
	writer := csv.NewWriter(w)
	header := make([]string, len(cols))
	for i, c := range cols {
		header[i] = c
	}
	if err := writer.Write(header); err != nil {
		return 0, err
	}
	raw := make([][]byte, len(cols))
	scanned := make([]any, len(cols))
	for i := range raw {
		scanned[i] = &raw[i]
	}
	count := 0
	for rows.Next() {
		if err := rows.Scan(scanned...); err != nil {
			return count, err
		}
		record := make([]string, len(cols))
		for i, value := range raw {
			record[i] = safeCell(string(value)) // a NULL column arrives as a nil slice
		}
		if err := writer.Write(record); err != nil {
			return count, err
		}
		count++
		if count >= MaxRows {
			break
		}
	}
	if err := rows.Err(); err != nil {
		return count, err
	}
	writer.Flush()
	return count, writer.Error()
}

// safeCell neutralises spreadsheet formula injection: a cell that begins with a
// formula marker is prefixed so Excel and Sheets treat it as text. Export files are
// opened by admins who paste them into other tools.
//
// Numeric columns are exempt. Coordinates and quantities legitimately render as "-3.2"
// or "+0.5", and rewriting them into "'-3.2" would corrupt the very figures an admin
// downloaded; a payload that is not a number still gets the guard.
func safeCell(value string) string {
	if value == "" {
		return value
	}
	switch value[0] {
	case '=', '+', '-', '@', '\t', '\r':
	default:
		return value
	}
	if _, err := strconv.ParseFloat(value, 64); err == nil {
		return value
	}
	return "'" + value
}
