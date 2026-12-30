package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.data.local.MonitoringRecordEntity
import ke.co.baharilink.baharimrv.data.local.SyncState
import ke.co.baharilink.baharimrv.data.remote.ConflictDto
import ke.co.baharilink.baharimrv.data.remote.SyncResultDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitoringSyncStateMachineTest {
    private fun record(clientId: String, state: SyncState = SyncState.ON_DEVICE) = MonitoringRecordEntity(
        clientId = clientId,
        serverId = if (state == SyncState.SUBMITTED) "srv-$clientId" else null,
        projectId = "p1",
        plotId = "plot-1",
        activityId = "act-1",
        latitude = -6.79,
        longitude = 39.20,
        gpsAccuracyMeters = 5.0,
        plantedCount = 100,
        aliveCount = 92,
        averageHeightMeters = 1.2,
        species = "Avicennia marina",
        deviceCapturedAtEpochMs = 1_730_000_000_000L,
        methodologyVersion = "1.0",
        schemaVersion = 1,
        syncState = state,
        contentCommitment = "commit-$clientId",
        createdAtEpochMs = 1_730_000_000_000L,
        updatedAtEpochMs = 1_730_000_000_000L,
        observations = "some notes",
        coordinateSource = "gps",
    )

    @Test
    fun pendingSelectionIncludesOnlyOnDeviceAndRetryableFailed() {
        val onDevice = record("a", SyncState.ON_DEVICE)
        val retryable = record("b", SyncState.SYNC_FAILED).copy(retryableFailure = true)
        val permanent = record("c", SyncState.SYNC_FAILED).copy(retryableFailure = false)
        val conflict = record("d", SyncState.SYNC_CONFLICT)
        val uploading = record("e", SyncState.UPLOADING)
        val submitted = record("f", SyncState.SUBMITTED)

        val candidates = listOf(onDevice, retryable, permanent, conflict, uploading, submitted).filter(::isAutoSyncCandidate)
        assertEquals(listOf("a", "b"), candidates.map { it.clientId })
    }

    @Test
    fun batchPlanCapsBatchAt50AndChunksAtFivePerRun() {
        assertEquals(50, SYNC_MAX_BATCH)
        assertEquals(5, SYNC_MAX_CHUNKS_PER_RUN)
        val many = (1..275).map { record("id-${it.toString().padStart(4, '0')}") }
        val plan = planSyncBatches(many)
        assertEquals(5, plan.batches.size)
        assertTrue(plan.batches.all { it.size == 50 })
        assertEquals(250, plan.selectedCount)
        assertEquals(25, plan.remainingCount)

        val small = planSyncBatches(many.take(51))
        assertEquals(listOf(50, 1), small.batches.map { it.size })
        assertEquals(0, small.remainingCount)
    }

    @Test
    fun omittedServerResultBecomesRetryableSyncFailed() {
        val decision = applySyncItemResult(record("a", SyncState.UPLOADING), null, 12345L)
        assertEquals(SyncState.SYNC_FAILED, decision.record.syncState)
        assertTrue(decision.record.retryableFailure)
        assertEquals("No sync result returned by server", decision.record.lastError)
        assertEquals(SyncItemCategory.RETRYABLE_FAILURE, decision.category)
    }

    @Test
    fun conflictResultNeverKeepsServerIdAndIsNotAutoRetryable() {
        val existing = record("a", SyncState.UPLOADING).copy(serverId = "stale-server-id")
        val decision = applySyncItemResult(
            existing,
            SyncResultDto(
                clientId = "a",
                monitoringRecordId = "srv-other-version",
                status = "sync_conflict",
                conflict = ConflictDto(serverVersion = "7", detail = "Server version differs from local capture"),
            ),
            99L,
        )
        assertEquals(SyncState.SYNC_CONFLICT, decision.record.syncState)
        assertNull(decision.record.serverId)
        assertFalse(decision.record.retryableFailure)
        assertEquals("Server version differs from local capture", decision.record.lastError)
        assertEquals(SyncItemCategory.CONFLICT, decision.category)
    }

    @Test
    fun failedAndUnknownStatusesAreNonRetryableAndRetryableRespectively() {
        val failed = applySyncItemResult(
            record("a", SyncState.UPLOADING),
            SyncResultDto(clientId = "a", status = "failed", error = "Species is required"),
            10L,
        )
        assertEquals(SyncState.SYNC_FAILED, failed.record.syncState)
        assertFalse(failed.record.retryableFailure)
        assertEquals("Species is required", failed.record.lastError)
        assertEquals(SyncItemCategory.PERMANENT_FAILURE, failed.category)

        val unknown = applySyncItemResult(
            record("b", SyncState.UPLOADING),
            SyncResultDto(clientId = "b", status = "processing_weird"),
            11L,
        )
        assertEquals(SyncState.SYNC_FAILED, unknown.record.syncState)
        assertTrue(unknown.record.retryableFailure)
        assertEquals(SyncItemCategory.RETRYABLE_FAILURE, unknown.category)
    }

    @Test
    fun acceptedStatusMapsServerStateReceiptFallbackAndSignatureFlag() {
        val now = 1_800_000_000_000L
        val parsedReceipt = 1_799_000_000_000L
        val signed = applySyncItemResult(
            record("a", SyncState.UPLOADING),
            SyncResultDto(
                clientId = "a",
                monitoringRecordId = "srv-1",
                status = "submitted",
                signed = true,
                serverReceiptTime = java.time.Instant.ofEpochMilli(parsedReceipt).toString(),
            ),
            now,
        )
        assertEquals(SyncState.SUBMITTED, signed.record.syncState)
        assertEquals("srv-1", signed.record.serverId)
        assertEquals(parsedReceipt, signed.record.serverReceiptAtEpochMs)
        assertEquals("IDENTITY_SIGNATURE_VERIFIED", signed.record.attestationStatus)
        assertNull(signed.record.lastError)

        val fallback = applySyncItemResult(
            record("b", SyncState.UPLOADING),
            SyncResultDto(clientId = "b", monitoringRecordId = "srv-2", status = "awaiting_verification", signed = false, serverReceiptTime = "not-a-date"),
            now,
        )
        assertEquals(SyncState.AWAITING_VERIFICATION, fallback.record.syncState)
        assertEquals(now, fallback.record.serverReceiptAtEpochMs)
        assertEquals("IDENTITY_SIGNATURE_PENDING", fallback.record.attestationStatus)
    }

    @Test
    fun wholeBatchHttpPolicyNeverTurnsRowsIntoBlanketConflicts() {
        for (code in listOf(408, 429, 500, 502, 503)) {
            val decision = batchHttpFailureDecision(code, "{\"message\":\"busy\"}")
            assertEquals(BatchHttpAction.RETRY_ON_DEVICE, decision.action)
            assertTrue(decision.message.contains(code.toString()))
            assertTrue(decision.message.contains("busy"))
            assertTrue(applyBatchHttpFailure(listOf(record("a", SyncState.UPLOADING)), decision, 1L)
                .all { it.syncState == SyncState.ON_DEVICE && it.retryableFailure })
        }

        val unauthorized = batchHttpFailureDecision(401)
        assertEquals(BatchHttpAction.RETRY_ON_DEVICE, unauthorized.action)
        assertEquals(SyncState.ON_DEVICE, applyBatchHttpFailure(listOf(record("a", SyncState.UPLOADING)), unauthorized, 1L).single().syncState)

        val conflictHttp = batchHttpFailureDecision(409)
        assertEquals(BatchHttpAction.RETRY_ON_DEVICE, conflictHttp.action)
        assertTrue(applyBatchHttpFailure(listOf(record("a", SyncState.UPLOADING)), conflictHttp, 1L).none { it.syncState == SyncState.SYNC_CONFLICT })

        for (code in listOf(400, 403, 422)) {
            val decision = batchHttpFailureDecision(code, "<html>gateway dump</html>")
            assertEquals(BatchHttpAction.NON_RETRYABLE_FAILED, decision.action)
            val applied = applyBatchHttpFailure(listOf(record("a", SyncState.UPLOADING)), decision, 1L).single()
            assertEquals(SyncState.SYNC_FAILED, applied.syncState)
            assertFalse(applied.retryableFailure)
        }
    }

    @Test
    fun headerSummaryOnlyShowsSyncedGreenWhenCompletelyClear() {
        val clear = syncHeaderSummary(0, 0, 0, 0)
        assertEquals("Synced", clear.text)
        assertEquals(HeaderChipTone.POSITIVE, clear.tone)

        val evOnly = syncHeaderSummary(pendingCount = 0, pendingEvidenceCount = 3, conflictCount = 0, failedCount = 0)
        assertTrue(evOnly.text.contains("3"))
        assertEquals(HeaderChipTone.WARNING, evOnly.tone)

        val conflict = syncHeaderSummary(0, 0, conflictCount = 2, failedCount = 0)
        assertEquals(HeaderChipTone.ERROR, conflict.tone)

        val nonRetryableFailed = syncHeaderSummary(0, 0, 0, failedCount = 1)
        assertTrue(nonRetryableFailed.tone != HeaderChipTone.POSITIVE)
    }

    @Test
    fun networkFailureResetsToOnDeviceAndOutcomeReflectsEvidenceFailures() {
        val recovered = applyNetworkFailure(listOf(record("a", SyncState.UPLOADING)), nowEpochMs = 50L).single()
        assertEquals(SyncState.ON_DEVICE, recovered.syncState)
        assertTrue(recovered.retryableFailure)

        assertEquals(
            SyncOutcomeKind.RETRY,
            resolveSyncOutcomeKind(
                processedAnyRecord = false,
                sawRecordRetry = false,
                sawNonRetryableFailure = false,
                evidenceStats = EvidenceUploadStats(attempted = 2, uploaded = 1, failedRetryable = 1),
            ),
        )
        assertEquals(
            SyncOutcomeKind.EMPTY,
            resolveSyncOutcomeKind(false, false, false, EvidenceUploadStats()),
        )
        assertEquals(
            SyncOutcomeKind.FAILURE,
            resolveSyncOutcomeKind(true, false, true, EvidenceUploadStats()),
        )
        assertEquals(
            SyncOutcomeKind.SUCCESS,
            resolveSyncOutcomeKind(true, false, false, EvidenceUploadStats(attempted = 1, uploaded = 1)),
        )
    }
}
