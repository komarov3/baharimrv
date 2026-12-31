package satellite

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"strings"
	"time"

	"github.com/baharilink/baharimrv/internal/domain"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
	"gorm.io/gorm"
	"gorm.io/gorm/clause"
)

// The job lifecycle. A job is queued by a request, claimed by a poller, and finished
// exactly once; the database holds the state so a restart cannot strand a project.
const (
	JobQueued   = "queued"
	JobRunning  = "running"
	JobComplete = "complete"
	JobFailed   = "failed"
)

const (
	// refreshRateLimit is spec section 7.3: six queued computations per project per
	// hour. A tap that finds an open job is answered from the database and never
	// reaches the worker, so it is not what this limit is protecting.
	refreshRateLimit  = 6
	refreshRateWindow = time.Hour
	refreshPoll       = 15 * time.Second

	// jobAttempts and jobRetryDelay implement "retried by the job" from spec section
	// 7.4. Only a provider fault is retried: a missing project or a refused write will
	// be refused again, and retrying it only delays the answer.
	jobAttempts   = 2
	jobRetryDelay = 10 * time.Second

	// jobTimeout bounds one job. A compute makes at most four worker calls and the
	// seam allows 180 s each, so two attempts fit inside this with room to spare.
	jobTimeout = 30 * time.Minute
	// stuckJobAfter is when a running job is presumed dead rather than slow. It is
	// longer than jobTimeout so a live computation is never reaped, and it exists
	// because a process that died mid-run would otherwise hold the single-flight lock
	// forever and lock the project out of refresh.
	stuckJobAfter = 40 * time.Minute

	// tilePruneInterval is how often the refresh loop looks at the tile volume. It is
	// deliberately far slower than the job poll: a sweep walks a directory tree, and
	// tiles left behind are wasted disk rather than a wrong figure.
	tilePruneInterval = 6 * time.Hour
)

// openJobPredicate is the arbiter for the partial unique index. It is written as
// literals because PostgreSQL infers a partial index by matching this predicate
// against the index's own, and the two have to be the same expression. The values are
// this package's constants, not input.
var openJobPredicate = clause.Expr{SQL: fmt.Sprintf("status IN ('%s','%s')", JobQueued, JobRunning)}

// RefreshView is the job envelope from spec section 7.3. The error is a sentence this
// package wrote for a client, never the worker's or a catalog's own text, which can
// carry internal addresses.
type RefreshView struct {
	JobID         string     `json:"jobId"`
	Status        string     `json:"status"`
	SummaryID     string     `json:"summaryId,omitempty"`
	ActivityID    string     `json:"activityId,omitempty"`
	ObservationID string     `json:"observationId,omitempty"`
	Error         string     `json:"error,omitempty"`
	StartedAt     *time.Time `json:"startedAt"`
	FinishedAt    *time.Time `json:"finishedAt"`
}

func refreshViewOf(job models.SatelliteRefreshJob) RefreshView {
	return RefreshView{
		JobID: job.ID, Status: job.Status, SummaryID: job.SummaryID, Error: job.Error,
		ActivityID: job.ActivityID, ObservationID: job.ObservationID,
		StartedAt: job.StartedAt, FinishedAt: job.FinishedAt,
	}
}

// QueueRefresh records one computation request. The second return value reports
// whether this request became a job: false means one was already open, and the view is
// that job, which is what the caller shows instead of a second spinner.
func (s *Service) QueueRefresh(projectID, requestedBy, reason string) (RefreshView, bool, error) {
	var view RefreshView
	var inserted bool
	err := s.db.Transaction(func(tx *gorm.DB) error {
		var err error
		view, inserted, err = s.queueRefresh(tx, projectID, requestedBy, reason, nil)
		return err
	})
	if err != nil {
		return RefreshView{}, false, err
	}
	return view, inserted, nil
}

// queueRefresh requires a transaction. The no-op project write serializes the rate
// check and insert for both manual refreshes and automatic baselines, without
// changing the project's UpdatedAt. A request is rechecked only after that lock.
func (s *Service) queueRefresh(tx *gorm.DB, projectID, requestedBy, reason string, request *models.ActivityNdviRequest) (RefreshView, bool, error) {
	locked := tx.Model(&models.ConservationProject{}).Where("id = ?", projectID).
		UpdateColumn("id", gorm.Expr("id"))
	if locked.Error != nil {
		return RefreshView{}, false, fmt.Errorf("lock refresh project: %w", locked.Error)
	}
	if locked.RowsAffected == 0 {
		return RefreshView{}, false, gorm.ErrRecordNotFound
	}
	if request != nil {
		var project models.ConservationProject
		if err := tx.Select("status").First(&project, "id = ?", projectID).Error; err != nil {
			return RefreshView{}, false, err
		}
		if project.Status == "archived" {
			return RefreshView{}, false, nil
		}
		// Lock the request too, so an explicit recapture cannot race its admission.
		err := tx.Clauses(clause.Locking{Strength: "UPDATE"}).
			Where("activity_id = ? AND project_id = ? AND status = ?", request.ActivityID, projectID, models.ActivityNdviWaiting).
			First(request).Error
		if errors.Is(err, gorm.ErrRecordNotFound) {
			return RefreshView{}, false, nil
		}
		if err != nil {
			return RefreshView{}, false, err
		}
		requestedBy = request.RequestedBy
	}

	var recent int64
	if err := tx.Model(&models.SatelliteRefreshJob{}).
		Where("project_id = ? AND created_at >= ?", projectID, s.now().UTC().Add(-refreshRateWindow)).
		Count(&recent).Error; err != nil {
		return RefreshView{}, false, fmt.Errorf("count recent refreshes: %w", err)
	}
	if recent >= refreshRateLimit {
		return RefreshView{}, false, &domain.Error{
			Kind: domain.Kind{Status: http.StatusTooManyRequests},
			Code: "satellite_refresh_rate_limited",
			Message: fmt.Sprintf("This project has already requested %d imagery refreshes in the last hour. Try again later.",
				refreshRateLimit),
		}
	}

	now := s.now().UTC()
	job := models.SatelliteRefreshJob{
		ID: uuid.NewString(), ProjectID: projectID, Status: JobQueued,
		RequestedBy: requestedBy, Reason: reason, CreatedAt: now, UpdatedAt: now,
	}
	if request != nil {
		job.ActivityID = request.ActivityID
	}
	result := tx.Clauses(clause.OnConflict{
		Columns:     []clause.Column{{Name: "project_id"}},
		TargetWhere: clause.Where{Exprs: []clause.Expression{openJobPredicate}},
		DoNothing:   true,
	}).Create(&job)
	if result.Error != nil {
		return RefreshView{}, false, fmt.Errorf("queue refresh: %w", result.Error)
	}
	if result.RowsAffected > 0 {
		return refreshViewOf(job), true, nil
	}

	open, ok, err := openRefreshJob(tx, projectID)
	if err != nil {
		return RefreshView{}, false, err
	}
	if !ok {
		// The job that blocked this one finished between the insert and the read, so
		// there is nothing to point at. Saying so beats returning an empty job id.
		return RefreshView{}, false, domain.Reject("the previous refresh finished as this one was requested; try again")
	}
	return open, false, nil
}

// OpenRefreshJob is the job holding a project's single-flight lock, if any.
func (s *Service) OpenRefreshJob(projectID string) (RefreshView, bool, error) {
	return openRefreshJob(s.db, projectID)
}

func openRefreshJob(db *gorm.DB, projectID string) (RefreshView, bool, error) {
	var job models.SatelliteRefreshJob
	err := db.Where("project_id = ? AND status IN (?,?)", projectID, JobQueued, JobRunning).
		Order("created_at").Order("id").First(&job).Error
	if errors.Is(err, gorm.ErrRecordNotFound) {
		return RefreshView{}, false, nil
	}
	if err != nil {
		return RefreshView{}, false, err
	}
	return refreshViewOf(job), true, nil
}

// RefreshJob reads one job, scoped to the project so a member of one project cannot
// watch another's queue by guessing an id.
func (s *Service) RefreshJob(projectID, jobID string) (RefreshView, error) {
	var job models.SatelliteRefreshJob
	if err := s.db.Where("id = ? AND project_id = ?", jobID, projectID).First(&job).Error; err != nil {
		return RefreshView{}, fmt.Errorf("refresh job %s: %w", jobID, err)
	}
	return refreshViewOf(job), nil
}

// RunRefreshLoop drains the queue until ctx is cancelled. It runs one pass immediately
// so jobs queued before a restart are not left waiting for the first tick.
//
// The volume sweep rides the same goroutine because it is the only loop that knows
// what imagery is current: scenes stop being served when a refresh lands, so the
// process that lands them is the one that can say which ones are dead.
func (s *Service) RunRefreshLoop(ctx context.Context) {
	ticker := time.NewTicker(refreshPoll)
	defer ticker.Stop()
	prune := time.NewTicker(tilePruneInterval)
	defer prune.Stop()
	for {
		if _, err := s.ProcessRefreshJobs(ctx); err != nil && ctx.Err() == nil {
			slog.Error("satellite refresh pass failed", "error", err)
		}
		// One sweep starts at boot so a volume orphaned while the process was down
		// does not wait out a whole interval after a restart.
		s.runTilePrune(ctx)
		select {
		case <-ctx.Done():
			return
		case <-prune.C:
			s.runTilePrune(ctx)
		case <-ticker.C:
		}
	}
}

// ProcessRefreshJobs runs one pass: reap jobs whose process died, then claim and
// compute whatever is queued. It returns how many jobs it finished, so a caller can
// drive a single pass without waiting on a ticker.
func (s *Service) ProcessRefreshJobs(ctx context.Context) (int, error) {
	if err := s.reapStuckJobs(ctx); err != nil {
		return 0, err
	}
	finished := 0
	for ctx.Err() == nil {
		if err := s.admitActivityRequests(ctx); err != nil {
			return finished, err
		}
		job, ok, err := s.claimJob(ctx)
		if err != nil {
			return finished, err
		}
		if !ok {
			return finished, nil
		}
		s.runJob(ctx, job)
		finished++
	}
	return finished, ctx.Err()
}

// claimJob takes the oldest queued job, but only if it is still queued when the write
// lands. Two pollers can select the same row; the conditional update is what decides
// which one runs it, and the loser ends its pass rather than spinning on a row another
// process owns.
func (s *Service) claimJob(ctx context.Context) (models.SatelliteRefreshJob, bool, error) {
	var job models.SatelliteRefreshJob
	err := s.db.WithContext(ctx).Where("status = ?", JobQueued).
		Order("created_at").Order("id").First(&job).Error
	if errors.Is(err, gorm.ErrRecordNotFound) {
		return models.SatelliteRefreshJob{}, false, nil
	}
	if err != nil {
		return models.SatelliteRefreshJob{}, false, err
	}
	now := s.now().UTC()
	result := s.db.WithContext(ctx).Model(&models.SatelliteRefreshJob{}).
		Where("id = ? AND status = ?", job.ID, JobQueued).
		Updates(map[string]any{"status": JobRunning, "started_at": now, "updated_at": now})
	if result.Error != nil {
		return models.SatelliteRefreshJob{}, false, result.Error
	}
	if result.RowsAffected == 0 {
		return models.SatelliteRefreshJob{}, false, nil
	}
	job.Status = JobRunning
	job.StartedAt = &now
	job.UpdatedAt = now
	return job, true, nil
}

func (s *Service) runJob(ctx context.Context, job models.SatelliteRefreshJob) {
	runCtx, cancel := context.WithTimeout(ctx, jobTimeout)
	defer cancel()

	var summary models.ProjectNdviSummary
	var observation models.SatelliteObservation
	var err error
	for attempt := 1; attempt <= jobAttempts; attempt++ {
		if job.ActivityID != "" {
			observation, err = s.ComputeActivityBaseline(runCtx, job)
		} else {
			summary, err = s.ComputeProjectSummary(runCtx, job.ProjectID, DefaultWindow)
		}
		if err == nil || !errors.Is(err, ErrProviderFailed) {
			break
		}
		if attempt == jobAttempts || !waitOut(runCtx, s.retryDelay*time.Duration(attempt)) {
			break
		}
	}

	now := s.now().UTC()
	updates := map[string]any{"finished_at": now, "updated_at": now}
	if err != nil {
		updates["status"] = JobFailed
		updates["error"] = jobFaultText(err)
		slog.Error("satellite refresh failed", "job", job.ID, "project", job.ProjectID, "error", err)
	} else {
		updates["status"] = JobComplete
		if job.ActivityID != "" {
			updates["observation_id"] = observation.ID
		} else {
			updates["summary_id"] = summary.ID
			// Best-effort tile render. A summary without tiles still stands on its
			// number; the overlay omits tileBaseUrl and the proxy answers 410 until
			// the next refresh paints pixels for the new scene.
			if renderErr := s.RenderActiveScene(runCtx, job.ProjectID); renderErr != nil {
				slog.Warn("satellite refresh did not paint tiles", "job", job.ID, "project", job.ProjectID, "error", renderErr)
			}
		}
	}
	if err := s.db.Model(&models.SatelliteRefreshJob{}).Where("id = ?", job.ID).Updates(updates).Error; err != nil {
		// The computation happened but its outcome is not recorded. The reaper frees
		// the lock later, and the summary row is still readable on its own.
		slog.Error("store satellite refresh outcome", "job", job.ID, "error", err)
	}
}

// waitOut reports whether the delay elapsed, and false when the caller was cancelled.
func waitOut(ctx context.Context, delay time.Duration) bool {
	timer := time.NewTimer(delay)
	defer timer.Stop()
	select {
	case <-ctx.Done():
		return false
	case <-timer.C:
		return true
	}
}

// jobFaultText is the whole of what a client is told about a failure. The detail goes
// to the log, because a worker's error can name an internal host and a catalog's can
// name a query, and neither belongs on a device.
func jobFaultText(err error) string {
	switch {
	case errors.Is(err, ErrProviderFailed):
		return "The imagery provider did not answer. Request a refresh to try again."
	case errors.Is(err, gorm.ErrRecordNotFound):
		return "The project or its methodology is no longer registered."
	case errors.Is(err, context.DeadlineExceeded), errors.Is(err, context.Canceled):
		return "The computation ran out of time. Request a refresh to try again."
	default:
		return "The computation could not be completed."
	}
}

const errInterrupted = "The computation was interrupted before it finished. Request a refresh to try again."

// reapStuckJobs frees the lock a dead process left behind. Without it a restart mid-run
// would leave the project permanently unable to refresh, because the partial unique
// index still sees a running job.
func (s *Service) reapStuckJobs(ctx context.Context) error {
	now := s.now().UTC()
	return s.db.WithContext(ctx).Model(&models.SatelliteRefreshJob{}).
		Where("status = ? AND started_at < ?", JobRunning, now.Add(-stuckJobAfter)).
		Updates(map[string]any{
			"status": JobFailed, "error": errInterrupted,
			"finished_at": now, "updated_at": now,
		}).Error
}

// HealthJobs is the job-backlog snapshot the admin route prints. Every field
// is a count so the operator can see whether the queue is draining without
// reading individual rows.
type HealthJobs struct {
	Waiting       int `json:"waiting"`
	Queued        int `json:"queued"`
	Running       int `json:"running"`
	Stuck         int `json:"stuck"`
	FailedLastDay int `json:"failedLastDay"`
}

// HealthJobs returns the backlog counts. A stuck job is a running one whose
// started_at is older than stuckJobAfter, the same predicate the reaper uses,
// so the admin sees exactly what the next sweep will free.
func (s *Service) HealthJobs() (HealthJobs, error) {
	var waiting int64
	if err := s.db.Model(&models.ActivityNdviRequest{}).Where("status = ?", models.ActivityNdviWaiting).Count(&waiting).Error; err != nil {
		return HealthJobs{}, err
	}
	var queued, running int64
	if err := s.db.Model(&models.SatelliteRefreshJob{}).Where("status = ?", JobQueued).Count(&queued).Error; err != nil {
		return HealthJobs{}, err
	}
	if err := s.db.Model(&models.SatelliteRefreshJob{}).Where("status = ?", JobRunning).Count(&running).Error; err != nil {
		return HealthJobs{}, err
	}
	cutoff := s.now().UTC().Add(-stuckJobAfter)
	var stuck int64
	if err := s.db.Model(&models.SatelliteRefreshJob{}).
		Where("status = ? AND started_at < ?", JobRunning, cutoff).Count(&stuck).Error; err != nil {
		return HealthJobs{}, err
	}
	var failed int64
	if err := s.db.Model(&models.SatelliteRefreshJob{}).
		Where("status = ? AND finished_at > ?", JobFailed, s.now().UTC().Add(-24*time.Hour)).Count(&failed).Error; err != nil {
		return HealthJobs{}, err
	}
	return HealthJobs{
		Waiting: int(waiting), Queued: int(queued), Running: int(running), Stuck: int(stuck), FailedLastDay: int(failed),
	}, nil
}

// PruneTileScenes removes tile scenes the projects no longer serve and that have
// been idle for the retention window. Nothing on the read path deletes them: a
// refresh appends a summary row naming a new scene, ReadTile starts serving that
// scene, and every PNG rendered for an earlier one stays on the volume with no
// address that can reach it. A worker-backed store keeps no local files, so this is
// a no-op there rather than a failure.
func (s *Service) PruneTileScenes(ctx context.Context) (int, error) {
	if s.tiles == nil {
		return 0, nil
	}
	retention := s.tileRetention
	if retention <= 0 {
		retention = DefaultTileRetention
	}
	return s.tiles.PruneScenes(ctx, s.now().UTC().Add(-retention), s.keepScene)
}

// keepScene answers for one "<project>/<scene>" directory. A scene survives while the
// project's newest summary still names it, in either half of the comparison: the
// current one is what ReadTile serves, and the baseline one is the granule the
// published change figure was measured on, so dropping it would leave a number on
// screen with no pixels behind it until the catalog surfaced that pass again.
func (s *Service) keepScene(prefix string) (bool, error) {
	parts := strings.SplitN(prefix, "/", 2)
	if len(parts) != 2 {
		return false, nil
	}
	var summary models.ProjectNdviSummary
	err := s.db.Where("project_id = ?", parts[0]).
		Order("period_end desc").Order("computed_at desc").Order("id desc").
		First(&summary).Error
	if errors.Is(err, gorm.ErrRecordNotFound) {
		return false, nil
	}
	if err != nil {
		return false, err
	}
	return parts[1] == summary.CurrentSceneID || parts[1] == summary.BaselineSceneID, nil
}

// runTilePrune sweeps the volume and logs what it gave back. A failure is logged and
// left alone: the tiles are still there for the next pass, and a deployment whose
// volume is not mounted would otherwise fail the refresh loop it rides in on.
func (s *Service) runTilePrune(ctx context.Context) {
	removed, err := s.PruneTileScenes(ctx)
	if err != nil {
		if ctx.Err() == nil {
			slog.Warn("satellite tile prune pass failed", "error", err)
		}
		return
	}
	if removed > 0 {
		slog.Info("satellite tiles pruned", "scenes", removed)
	}
}
