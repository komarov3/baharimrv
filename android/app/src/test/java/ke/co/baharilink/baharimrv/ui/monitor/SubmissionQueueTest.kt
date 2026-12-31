package ke.co.baharilink.baharimrv.ui.monitor

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.MonitoringRecordEntity
import ke.co.baharilink.baharimrv.data.local.MonitoringWithEvidence
import ke.co.baharilink.baharimrv.data.local.SyncState
import ke.co.baharilink.baharimrv.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Test

class SubmissionQueueTest {
    private fun record(clientId: String, state: SyncState) = MonitoringWithEvidence(
        record = MonitoringRecordEntity(
            clientId = clientId,
            userId = "monitor-1",
            projectId = "p1",
            plotId = "plot-1",
            activityId = "a1",
            latitude = -4.2765,
            longitude = 39.5569,
            gpsAccuracyMeters = 8.0,
            plantedCount = 120,
            aliveCount = 110,
            averageHeightMeters = 0.42,
            species = "Rhizophora mucronata",
            deviceCapturedAtEpochMs = 1_700_000_000_000L,
            methodologyVersion = "v1.0",
            schemaVersion = 2,
            syncState = state,
            contentCommitment = "commitment-$clientId",
            createdAtEpochMs = 1_700_000_000_000L,
            updatedAtEpochMs = 1_700_000_000_000L,
        ),
        evidence = emptyList(),
    )

    @Test
    fun anEmptyQueueSaysSoInsteadOfPrintingZeroes() {
        // The queue line is named copy now, so the test names the resource and its count argument.
        assertEquals(
            listOf(UiText(R.string.mon_queue_empty)),
            queueCountsLine(0, 0, 0, 0, 0),
        )
    }

    @Test
    fun eachCountKeepsItsOwnWordingAndOrder() {
        assertEquals(
            listOf(
                UiText(R.string.mon_queue_queued, listOf(2)),
                UiText(R.string.mon_queue_uploads_pending, listOf(1)),
                UiText(R.string.mon_queue_conflicts, listOf(3)),
                UiText(R.string.mon_queue_failed, listOf(4)),
                UiText(R.string.mon_queue_uploads_failed, listOf(5)),
            ),
            queueCountsLine(2, 1, 3, 4, 5),
        )
        assertEquals(listOf(UiText(R.string.mon_queue_conflicts, listOf(1))), queueCountsLine(0, 0, 1, 0, 0))
    }

    @Test
    fun actionableBucketHoldsTheStatesAUserCanActOn() {
        val rows = listOf(
            record("on-device", SyncState.ON_DEVICE),
            record("sync-failed", SyncState.SYNC_FAILED),
            record("verification-failed", SyncState.VERIFICATION_FAILED),
        )
        val (actionable, conflicted, settled) = bucketQueue(rows)
        assertEquals(listOf("on-device", "sync-failed", "verification-failed"), actionable.map { it.record.clientId })
        assertEquals(emptyList<String>(), conflicted.map { it.record.clientId })
        assertEquals(emptyList<String>(), settled.map { it.record.clientId })
    }

    @Test
    fun conflictsAreSeparateFromFailuresBecauseTheActionsDiffer() {
        val (actionable, conflicted, settled) = bucketQueue(
            listOf(record("c", SyncState.SYNC_CONFLICT), record("f", SyncState.SYNC_FAILED)),
        )
        assertEquals(listOf("c"), conflicted.map { it.record.clientId })
        assertEquals(listOf("f"), actionable.map { it.record.clientId })
        assertEquals(emptyList<String>(), settled.map { it.record.clientId })
    }

    @Test
    fun inFlightAndSettledStatesLandInSettledAndNothingIsDropped() {
        val states = SyncState.values().toList()
        val rows = states.mapIndexed { i, s -> record("r$i", s) }
        val (actionable, conflicted, settled) = bucketQueue(rows)
        val total = actionable.size + conflicted.size + settled.size
        assertEquals("every record lands in exactly one bucket", states.size, total)
        assertEquals(
            states.size - actionable.size - conflicted.size,
            settled.map { it.record.clientId }.size,
        )
    }

    @Test
    fun bucketingPreservesTheRepositoryOrderInsideEachGroup() {
        val (actionable, _, _) = bucketQueue(
            listOf(
                record("newest", SyncState.ON_DEVICE),
                record("conflict", SyncState.SYNC_CONFLICT),
                record("older", SyncState.SYNC_FAILED),
            ),
        )
        assertEquals(listOf("newest", "older"), actionable.map { it.record.clientId })
    }
}
