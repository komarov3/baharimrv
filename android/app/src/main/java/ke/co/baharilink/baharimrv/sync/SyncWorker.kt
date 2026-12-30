package ke.co.baharilink.baharimrv.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import ke.co.baharilink.baharimrv.data.repository.MonitoringRepository
import ke.co.baharilink.baharimrv.data.repository.SyncRunResult

const val SYNC_MAX_WORKER_ATTEMPTS = 8

/**
 * Pure mapping from sync outcome to a WorkManager result: retryable outcomes retry
 * while `runAttemptCount < maxAttempts`, then fail so WorkManager stops looping.
 */
fun toWorkerResult(
    outcome: SyncRunResult,
    runAttemptCount: Int,
    maxAttempts: Int = SYNC_MAX_WORKER_ATTEMPTS,
): ListenableWorker.Result = when (outcome) {
    SyncRunResult.EMPTY, SyncRunResult.SUCCESS -> ListenableWorker.Result.success()
    SyncRunResult.RETRY, SyncRunResult.FAILURE -> if (runAttemptCount < maxAttempts) {
        ListenableWorker.Result.retry()
    } else {
        ListenableWorker.Result.failure()
    }
}

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val repository: MonitoringRepository,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): ListenableWorker.Result {
        val outcome = repository.syncPending()
        val hasRetryableWork = repository.lastSyncSummary?.hasRetryableWork
            ?: (outcome == SyncRunResult.RETRY || outcome == SyncRunResult.FAILURE)
        // Non-retryable rejections are persisted on the row for manual action;
        // they must not drive WorkManager into a backoff retry loop.
        val workerOutcome = if (outcome == SyncRunResult.FAILURE && !hasRetryableWork) {
            SyncRunResult.SUCCESS
        } else {
            outcome
        }
        return toWorkerResult(workerOutcome, runAttemptCount, SYNC_MAX_WORKER_ATTEMPTS)
    }
}
