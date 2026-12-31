package ke.co.baharilink.baharimrv.ui.verification

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.QueueItemDto
import ke.co.baharilink.baharimrv.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure logic behind the verifier queue: the server's ordering, and how a row is labelled ready or
 * blocked from the counts `GET /api/v1/verification-requests` returns.
 *
 * The wording itself lives in `res/values/strings.xml` and `res/values-sw/strings.xml`, so these
 * assertions pin the resource the rule chooses together with the arguments it passes. The English
 * sentences are unchanged from design/value-and-trust.html; they are just no longer built in Kotlin.
 */
class VerifierQueueTest {
    private fun item(
        id: String,
        requestedAt: String? = "2026-12-01T08:00:00Z",
        records: Int = 3,
        evidence: Int = 4,
        unsigned: Int = 0,
        status: String = "requested",
    ) = QueueItemDto(
        id = id,
        activityId = "activity-$id",
        projectName = "Project $id",
        plotCode = "PLOT-$id",
        status = status,
        requestedAt = requestedAt,
        methodologyVersion = "v1.2",
        evidenceCount = evidence,
        recordsCount = records,
        unsignedRecords = unsigned,
    )

    @Test
    fun oldestRequestFirstMatchesTheServerOrder() {
        val rows = listOf(
            item("c", "2026-12-20T09:00:00Z"),
            item("a", "2026-12-01T08:00:00Z"),
            item("b", "2026-12-11T08:30:00Z"),
        )
        assertEquals(listOf("a", "b", "c"), sortedVerifierQueue(rows).map { it.id })
    }

    @Test
    fun sameSecondKeepsServerOrderAndNothingIsDropped() {
        val rows = listOf(item("x", "2026-12-01T08:00:00Z"), item("y", "2026-12-01T08:00:00Z"))
        assertEquals(listOf("x", "y"), sortedVerifierQueue(rows).map { it.id })
        assertEquals(rows.size, sortedVerifierQueue(rows.reversed()).size)
    }

    @Test
    fun anUnreadableTimestampSinksToTheEndInsteadOfHidingTheRow() {
        val rows = listOf(
            item("broken", "not-a-date"),
            item("missing", null),
            item("old", "2026-01-05T00:00:00Z"),
        )
        assertEquals(listOf("old", "broken", "missing"), sortedVerifierQueue(rows).map { it.id })
        assertNull(parseRequestedEpochMs("not-a-date"))
        assertNull(parseRequestedEpochMs("   "))
        assertEquals(1_700_000_000_000L, parseRequestedEpochMs("2023-11-14T22:13:20Z"))
    }

    @Test
    fun unsignedRecordsAlwaysBlockEvenWhenEvidenceLooksComplete() {
        val row = item("u", records = 5, evidence = 12, unsigned = 2)
        val readiness = queueReadiness(row)
        assertEquals(QueueReadiness.Blocked, readiness.readiness)
        assertEquals(UiText(R.string.queue_label_unsigned, listOf("2")), readiness.label)
        // The frame words this line verbatim; the counts above it are the row's own.
        assertEquals(UiText(R.string.queue_unsigned_line, listOf("2")), readiness.detail)
        assertTrue(row.blockedInQueue())
    }

    @Test
    fun oneUnsignedRecordStillGetsTheTriageLine() {
        val readiness = queueReadiness(item("u1", unsigned = 1))
        assertEquals(UiText(R.string.queue_label_unsigned, listOf("1")), readiness.label)
        assertEquals(UiText(R.string.queue_unsigned_line, listOf("1")), readiness.detail)
    }

    @Test
    fun aSignedRowCarriesNoTriageLineAtAll() {
        assertNull(queueUnsignedLine(item("clean", unsigned = 0)))
        assertNull(queueUnsignedLine(item("neg", unsigned = -1)))
    }

    @Test
    fun noMonitoringRecordsIsBlockedBecauseNothingIsMeasuredYet() {
        val readiness = queueReadiness(item("r", records = 0, evidence = 0))
        assertEquals(QueueReadiness.Blocked, readiness.readiness)
        assertEquals(UiText(R.string.queue_label_no_records), readiness.label)
    }

    @Test
    fun recordsWithoutEvidenceFilesAreThinNotBlocked() {
        val row = item("e", records = 4, evidence = 0)
        val readiness = queueReadiness(row)
        assertEquals(QueueReadiness.Limited, readiness.readiness)
        assertFalse("a missing file is not an identity problem", row.blockedInQueue())
    }

    @Test
    fun aClearRowIsReadyAndSaysSoWithoutInventingAStatus() {
        val readiness = queueReadiness(item("ok", records = 4, evidence = 2))
        assertEquals(QueueReadiness.Ready, readiness.readiness)
        assertEquals(UiText(R.string.queue_label_no_blockers), readiness.label)
        assertNull(readiness.detail)
    }

    @Test
    fun everyRowLandsInExactlyOneBucket() {
        val rows = listOf(
            item("blocked-unsigned", unsigned = 3),
            item("blocked-no-records", records = 0),
            item("limited", records = 2, evidence = 0),
            item("ready", records = 2, evidence = 6),
            item("ready-two", records = 7, evidence = 1),
        )
        val counts = queueCounts(rows)
        assertEquals(5, counts.total)
        assertEquals(2, counts.blocked)
        assertEquals(1, counts.limited)
        assertEquals(2, counts.ready)
        assertEquals(counts.total, counts.blocked + counts.limited + counts.ready)
    }

    @Test
    fun filtersPartitionTheQueueOnTheSameRuleAsTheCounts() {
        val rows = listOf(
            item("b1", unsigned = 1),
            item("b2", records = 0),
            item("l1", records = 2, evidence = 0),
            item("r1", records = 2, evidence = 3),
        )
        val blocked = visibleQueue(rows, QueueFilter.Blocked).map { it.id }
        val decidable = visibleQueue(rows, QueueFilter.Decidable).map { it.id }
        val all = visibleQueue(rows, QueueFilter.All).map { it.id }
        assertEquals(listOf("b1", "b2"), blocked)
        assertEquals(listOf("l1", "r1"), decidable)
        assertEquals(rows.size, all.size)
        assertEquals(rows.size, blocked.size + decidable.size)
    }

    @Test
    fun theAppBarCountIsHonestAboutAnEmptyAndABlockedQueue() {
        assertEquals(UiText(R.string.queue_subtitle_empty), queueSubtitle(queueCounts(emptyList())))
        val rows = listOf(item("a"), item("b", unsigned = 2))
        assertEquals(
            UiText(R.string.queue_subtitle_blocked, listOf("2", "1")),
            queueSubtitle(queueCounts(rows)),
        )
        assertEquals(
            UiText(R.string.queue_subtitle_clear, listOf("2")),
            queueSubtitle(queueCounts(listOf(item("a"), item("b")))),
        )
    }

    @Test
    fun theSummaryLineNamesTheGapsRatherThanAScore() {
        val counts = queueCounts(listOf(item("a", unsigned = 2), item("b", records = 2, evidence = 0), item("c")))
        assertEquals(
            listOf(
                UiText(R.string.queue_summary_awaiting_other, listOf("3")),
                UiText(R.string.queue_summary_blocked, listOf("1")),
                UiText(R.string.queue_summary_no_files, listOf("1")),
            ),
            queueSummaryLines(counts),
        )
        assertEquals(
            listOf(
                UiText(R.string.queue_summary_awaiting_one, listOf("1")),
                UiText(R.string.queue_summary_clean),
            ),
            queueSummaryLines(queueCounts(listOf(item("c")))),
        )
        assertEquals(
            listOf(UiText(R.string.queue_summary_awaiting_other, listOf("0"))),
            queueSummaryLines(queueCounts(emptyList())),
        )
    }

    @Test
    fun rowLinesAreComposedExactlyAsTheFrameSpecifiesThem() {
        // design/value-and-trust.html gives a queue row three lines: project + status pill,
        // "plot • records • evidence", then "Requested … • methodology …". Pinning the whole
        // string, separators included, so a future rewrite cannot quietly re-invent the row.
        val row = item("p", records = 1200, evidence = 3)
        assertEquals(
            UiText(R.string.queue_row_reference, listOf("PLOT-p", "1,200", "3")),
            queueReferenceLine(row),
        )
        // The timestamp is formatted for the device, so the assertion pins the resource and the
        // methodology argument rather than the rendered sentence.
        val requested = queueRequestedLine(row)
        assertEquals(R.string.queue_row_requested, requested.id)
        assertEquals("v1.2", requested.args[1])
    }

    @Test
    fun aMissingFieldIsSaidOutLoudRatherThanLeftBlank() {
        val sparse = item("p").copy(plotCode = "  ", methodologyVersion = null, requestedAt = null)
        assertEquals(
            UiText(R.string.queue_row_reference_no_plot, listOf("3", "4")),
            queueReferenceLine(sparse),
        )
        val sparseRequested = queueRequestedLine(sparse)
        assertEquals(R.string.queue_row_requested_unspecified, sparseRequested.id)
        assertEquals(1, sparseRequested.args.size)
    }

    @Test
    fun theUnsignedSentenceIsTheOnlyPreReadTriageCopy() {
        // The frame caption makes the unsigned count the row's single triage signal; the readiness
        // sentence is for the detail pane, and a clean request gets no invented blocker text.
        val blocked = queueReadiness(item("u", unsigned = 2))
        assertEquals(UiText(R.string.queue_label_unsigned, listOf("2")), blocked.label)
        assertEquals(UiText(R.string.queue_unsigned_line, listOf("2")), blocked.detail)
        assertNull(queueReadiness(item("clean")).detail)
    }
}
