package ke.co.baharilink.baharimrv.domain

import java.util.Collections
import ke.co.baharilink.baharimrv.data.local.EvidenceEntity
import ke.co.baharilink.baharimrv.data.local.EvidenceKind
import ke.co.baharilink.baharimrv.data.local.EvidenceUploadState
import ke.co.baharilink.baharimrv.data.local.MonitoringRecordEntity
import ke.co.baharilink.baharimrv.data.local.SyncState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitoringSyncEvidenceRunnerTest {
    private val copy = SyncCopy(
        noServerResult = "No sync result returned by server",
        conflictFallback = "A different version of this record is already stored on the server. Resubmit corrections as a new record.",
        serverRejected = "The server rejected this record",
        offline = "No server connection; the local record is preserved",
        offlineFallback = "No server connection",
        evidenceUnavailable = "Local evidence file is unavailable",
        evidenceUploadFailed = "Evidence upload failed",
        evidenceHashMismatch = "Uploaded evidence sha256 did not match local hash",
        blank = "blank",
        unsupportedState = { state -> "Server returned an unsupported sync state '$state'" },
        httpFailed = { code, suffix -> "Sync failed with HTTP $code$suffix" },
    )

    private fun evidence(id: String, recordId: String = "rec-1") = EvidenceEntity(
        clientId = id,
        userId = "monitor-1",
        recordClientId = recordId,
        kind = EvidenceKind.PHOTO,
        localUri = "file:///evidence/$id.jpg",
        originalFileName = "$id.jpg",
        mimeType = "image/jpeg",
        sizeBytes = 128L,
        sha256 = "hash-$id",
        capturedAtEpochMs = 1_700_000_000_000L,
        uploadState = EvidenceUploadState.PENDING,
    )

    private fun parent(serverId: String?, state: SyncState) = MonitoringRecordEntity(
        clientId = "rec-1",
        userId = "monitor-1",
        serverId = serverId,
        projectId = "p",
        plotId = "plot",
        activityId = "act",
        latitude = 0.0,
        longitude = 0.0,
        gpsAccuracyMeters = 5.0,
        plantedCount = 10,
        aliveCount = 9,
        averageHeightMeters = 1.0,
        species = "Sonneratia alba",
        deviceCapturedAtEpochMs = 1L,
        methodologyVersion = "v1",
        schemaVersion = 1,
        syncState = state,
        contentCommitment = "c",
        createdAtEpochMs = 1L,
        updatedAtEpochMs = 1L,
    )

    @Test
    fun continuesAfterPerItemFailuresAndPersistsErrorAndRetryFlag() = runBlocking {
        val items = listOf(evidence("ok"), evidence("busy"), evidence("denied"), evidence("corrupt"))
        val uploaded = mutableListOf<String>()
        val failures = Collections.synchronizedList(mutableListOf<Triple<String, String, Boolean>>())
        val uploading = mutableListOf<String>()
        var networkCalls = 0

        val runner = EvidenceSyncRunner(
            loadCandidates = { items },
            targetForRecord = { EvidenceUploadTarget("srv-rec") },
            localFileProblem = { item -> if (item.clientId == "corrupt") "Local evidence file is missing" else null },
            markUploading = { uploading.add(it) },
            markUploaded = { id, _ -> uploaded.add(id) },
            markFailed = { id, msg, retryable -> failures.add(Triple(id, msg, retryable)) },
            copy = copy,
            upload = { item, _ ->
                networkCalls++
                when (item.clientId) {
                    "ok" -> EvidenceAttemptResult.Success("srv-ev-1", item.sha256)
                    "busy" -> EvidenceAttemptResult.Failure("Evidence upload failed (HTTP 503)", retryable = true)
                    else -> EvidenceAttemptResult.Failure("Evidence upload failed (HTTP 400)", retryable = false)
                }
            },
        )

        val stats = runner.runOnce()
        assertEquals(3, networkCalls) // corrupt local file never hits the network
        assertEquals(listOf("ok"), uploaded)
        assertEquals(3, stats.attempted)
        assertEquals(1, stats.uploaded)
        assertEquals(1, stats.failedRetryable)
        assertEquals(1, stats.failedPermanent)
        assertTrue(stats.failedRetryable > 0)
        assertEquals(3, failures.size)
        val busy = failures.first { it.first == "busy" }
        assertTrue(busy.third)
        assertTrue(busy.second.contains("503"))
        val corrupt = failures.first { it.first == "corrupt" }
        assertTrue(!corrupt.third)
        assertEquals("Local evidence file is missing", corrupt.second)
    }

    @Test
    fun sha256MismatchOnServerResponseIsFailedNotMarkedUploaded() = runBlocking {
        val uploaded = mutableListOf<String>()
        val failures = mutableListOf<Pair<String, Boolean>>()
        val runner = EvidenceSyncRunner(
            loadCandidates = { listOf(evidence("a")) },
            targetForRecord = { EvidenceUploadTarget("srv-rec") },
            localFileProblem = { null },
            markUploading = {},
            markUploaded = { id, _ -> uploaded.add(id) },
            markFailed = { id, _, retryable -> failures.add(id to retryable) },
            copy = copy,
            upload = { _, _ -> EvidenceAttemptResult.Success("srv-ev", "different-sha256") },
        )
        val stats = runner.runOnce()
        assertTrue(uploaded.isEmpty())
        assertEquals(1, stats.failedPermanent)
        assertEquals(listOf("a" to false), failures)
    }

    @Test
    fun eligibilityRequiresServerRecordIdAndNonConflictState() {
        assertTrue(isEvidenceEligibleForRecord(parent("srv-1", SyncState.SUBMITTED)))
        assertTrue(!isEvidenceEligibleForRecord(parent(null, SyncState.SUBMITTED)))
        assertTrue(!isEvidenceEligibleForRecord(parent("srv-1", SyncState.SYNC_CONFLICT)))
        assertTrue(!isEvidenceEligibleForRecord(null))

        assertTrue(isEvidenceHttpRetryable(408))
        assertTrue(isEvidenceHttpRetryable(429))
        assertTrue(isEvidenceHttpRetryable(500))
        assertTrue(!isEvidenceHttpRetryable(400))
        assertTrue(!isEvidenceHttpRetryable(403))
        assertTrue(!isEvidenceHttpRetryable(401))
    }

    @Test
    fun cancellationIsRethrownNotConvertedToFailure() = runBlocking {
        var caught = false
        val runner = EvidenceSyncRunner(
            loadCandidates = { listOf(evidence("a")) },
            targetForRecord = { EvidenceUploadTarget("srv-rec") },
            localFileProblem = { null },
            markUploading = {},
            markUploaded = { _, _ -> },
            markFailed = { _, _, _ -> throw AssertionError("Cancellation must not mark failure") },
            copy = copy,
            upload = { _, _ -> throw CancellationException("cancelled") },
        )
        try {
            runner.runOnce()
        } catch (cancelled: CancellationException) {
            caught = true
        }
        assertTrue(caught)
    }
}
