package ke.co.baharilink.baharimrv.sync

import androidx.work.ListenableWorker
import ke.co.baharilink.baharimrv.data.repository.SyncRunResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitoringSyncWorkerResultTest {
    @Test
    fun retryOutcomeRetriesUntilEightAttemptsThenFails() {
        assertEquals(8, SYNC_MAX_WORKER_ATTEMPTS)
        for (attempt in 0 until 8) {
            assertTrue(toWorkerResult(SyncRunResult.RETRY, attempt) is ListenableWorker.Result.Retry)
        }
        assertTrue(toWorkerResult(SyncRunResult.RETRY, 8) is ListenableWorker.Result.Failure)
        assertTrue(toWorkerResult(SyncRunResult.RETRY, 9) is ListenableWorker.Result.Failure)
        assertTrue(toWorkerResult(SyncRunResult.RETRY, 4, 5) is ListenableWorker.Result.Retry)
        assertTrue(toWorkerResult(SyncRunResult.RETRY, 5, 5) is ListenableWorker.Result.Failure)
    }

    @Test
    fun successAndEmptyAlwaysSucceedWithoutRetry() {
        assertTrue(toWorkerResult(SyncRunResult.SUCCESS, 0) is ListenableWorker.Result.Success)
        assertTrue(toWorkerResult(SyncRunResult.EMPTY, 7) is ListenableWorker.Result.Success)
    }
}
