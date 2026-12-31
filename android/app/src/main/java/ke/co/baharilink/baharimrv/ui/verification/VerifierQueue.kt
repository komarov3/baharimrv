package ke.co.baharilink.baharimrv.ui.verification

import java.time.Instant
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText
import java.time.OffsetDateTime
import java.time.ZoneId
import ke.co.baharilink.baharimrv.data.remote.QueueItemDto
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.formatInstantText
import ke.co.baharilink.baharimrv.ui.components.groupThousands

/**
 * The one definition of what a verification-queue row means. Any surface that lists queue rows reads
 * through these functions so a request can never be described as clear in one place and blocked in
 * another.
 *
 * Everything is computed from what `GET /api/v1/verification-requests` actually returns — `recordsCount`,
 * `evidenceCount`, `unsignedRecords` and the request status. No state is inferred from a missing field,
 * and a pending request is never presented as though it were already verified.
 */
internal enum class QueueReadiness {
    /** A decision here would rest on evidence the server itself flags as unproven. */
    Blocked,

    /** Decidable, but the claim is thinner than the counts suggest. */
    Limited,

    /** Nothing the queue data flags against a decision. */
    Ready,
}

/**
 * Readiness plus the exact words used for it. The label is the compact pill text; [detail] names the
 * underlying evidence state so the reader is not left guessing what "blocked" was measured against.
 * Both are [UiText] because these rules are pure JVM logic: the surface resolves them.
 */
internal data class QueueReadinessInfo(
    val readiness: QueueReadiness,
    val label: UiText,
    val detail: UiText?,
)

/**
 * The row's single pre-read triage line, worded exactly as the frame specifies it
 * (design/value-and-trust.html). Null when every record is signed, so a clean row carries
 * no warning at all. Both the queue row and the readiness detail read through this so the
 * sentence cannot drift between them.
 */
internal fun queueUnsignedLine(item: QueueItemDto): UiText? {
    if (item.unsignedRecords <= 0) return null
    return UiText(R.string.queue_unsigned_line, listOf(g(item.unsignedRecords)))
}

internal fun queueReadiness(item: QueueItemDto): QueueReadinessInfo {
    val unsigned = item.unsignedRecords
    val records = item.recordsCount
    return when {
        unsigned > 0 -> QueueReadinessInfo(
            readiness = QueueReadiness.Blocked,
            label = UiText(R.string.queue_label_unsigned, listOf(g(unsigned))),
            detail = queueUnsignedLine(item),
        )

        records <= 0 -> QueueReadinessInfo(
            readiness = QueueReadiness.Blocked,
            label = UiText(R.string.queue_label_no_records),
            detail = UiText(R.string.queue_detail_no_records),
        )

        item.evidenceCount <= 0 -> QueueReadinessInfo(
            readiness = QueueReadiness.Limited,
            label = UiText(R.string.queue_label_no_evidence_files),
            detail = UiText(R.string.queue_detail_no_evidence_files),
        )

        else -> QueueReadinessInfo(
            readiness = QueueReadiness.Ready,
            label = UiText(R.string.queue_label_no_blockers),
            detail = null,
        )
    }
}

internal fun QueueItemDto.blockedInQueue(): Boolean = queueReadiness(this).readiness == QueueReadiness.Blocked

/** RFC3339 as sent by the server; null when the field is absent or unreadable so sorting can't hide it. */
internal fun parseRequestedEpochMs(value: String?): Long? {
    if (value.isNullOrBlank()) return null
    return runCatching { OffsetDateTime.parse(value.trim()).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching {
            Instant.parse(value.trim()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrNull()
}

/**
 * `requested_at asc`, exactly the order `Queue()` in backend/internal/verification/service.go applies,
 * applied client-side as well so a reordered response still reads oldest-first. Rows whose timestamp
 * cannot be parsed sink to the end instead of being dropped, and the sort is stable so equally dated
 * requests keep the server's ordering.
 */
internal fun sortedVerifierQueue(items: List<QueueItemDto>): List<QueueItemDto> {
    val comparator = Comparator<QueueItemDto> { left, right ->
        val a = parseRequestedEpochMs(left.requestedAt)
        val b = parseRequestedEpochMs(right.requestedAt)
        when {
            a == null && b == null -> 0
            a == null -> 1
            b == null -> -1
            else -> a.compareTo(b)
        }
    }
    return items.sortedWith(comparator)
}

/** The filter pills on the queue screen. Bucket membership is decided here, not in the composable. */
internal enum class QueueFilter { All, Blocked, Decidable }

internal fun queueFilterLabel(filter: QueueFilter): UiText = when (filter) {
    QueueFilter.All -> UiText(R.string.queue_filter_all)
    QueueFilter.Blocked -> UiText(R.string.queue_status_blocked)
    QueueFilter.Decidable -> UiText(R.string.queue_filter_no_blockers)
}

internal fun matchesQueueFilter(item: QueueItemDto, filter: QueueFilter): Boolean = when (filter) {
    QueueFilter.All -> true
    QueueFilter.Blocked -> item.blockedInQueue()
    QueueFilter.Decidable -> !item.blockedInQueue()
}

internal fun visibleQueue(items: List<QueueItemDto>, filter: QueueFilter): List<QueueItemDto> =
    sortedVerifierQueue(items).filter { matchesQueueFilter(it, filter) }

/** How many rows fall in each bucket. [total] is always blocked + limited + ready. */
internal data class QueueCounts(
    val total: Int = 0,
    val blocked: Int = 0,
    val limited: Int = 0,
    val ready: Int = 0,
)

internal fun queueCounts(items: List<QueueItemDto>): QueueCounts {
    var blocked = 0
    var limited = 0
    var ready = 0
    items.forEach { item ->
        when (queueReadiness(item).readiness) {
            QueueReadiness.Blocked -> blocked++
            QueueReadiness.Limited -> limited++
            QueueReadiness.Ready -> ready++
        }
    }
    return QueueCounts(items.size, blocked, limited, ready)
}

/**
 * App-bar subtitle: the number of requests the server actually returned and how many of them carry a
 * blocker. An empty queue is said as empty rather than shown with optimistic zeroes.
 */
internal fun queueSubtitle(counts: QueueCounts): UiText = when {
    counts.total <= 0 -> UiText(R.string.queue_subtitle_empty)
    counts.blocked > 0 -> UiText(R.string.queue_subtitle_blocked, listOf(g(counts.total), g(counts.blocked)))
    else -> UiText(R.string.queue_subtitle_clear, listOf(g(counts.total)))
}

/**
 * One honest line over the whole fetch, so three pending requests never read as three approvals.
 * Returned as the pieces it joins, because the wording lives in resources: the surface resolves each
 * piece and rejoins them with the same separator.
 */
internal fun queueSummaryLines(counts: QueueCounts): List<UiText> = buildList {
    val awaiting = if (counts.total == 1) R.string.queue_summary_awaiting_one else R.string.queue_summary_awaiting_other
    add(UiText(awaiting, listOf(g(counts.total))))
    if (counts.blocked > 0) add(UiText(R.string.queue_summary_blocked, listOf(g(counts.blocked))))
    if (counts.limited > 0) add(UiText(R.string.queue_summary_no_files, listOf(g(counts.limited))))
    if (counts.total > 0 && counts.blocked == 0 && counts.limited == 0) add(UiText(R.string.queue_summary_clean))
}

/** Second line of a row, composed exactly as the frame specifies it. */
internal fun queueReferenceLine(item: QueueItemDto): UiText {
    val plot = item.plotCode?.trim()?.takeIf { it.isNotEmpty() }
    return if (plot == null) {
        UiText(R.string.queue_row_reference_no_plot, listOf(g(item.recordsCount), g(item.evidenceCount)))
    } else {
        UiText(R.string.queue_row_reference, listOf(plot, g(item.recordsCount), g(item.evidenceCount)))
    }
}

/** Third line of a row: when it arrived and the methodology version the decision binds to. */
internal fun queueRequestedLine(item: QueueItemDto): UiText {
    val stamp = formatInstantText(item.requestedAt)
    return if (item.methodologyVersion?.trim()?.isEmpty() == false) {
        UiText(R.string.queue_row_requested, listOf(stamp, item.methodologyVersion.trim()))
    } else {
        UiText(R.string.queue_row_requested_unspecified, listOf(stamp))
    }
}

/** Thousands grouping for display only — the server's integers stay exactly as received. */
internal fun groupedCount(value: Int): String = g(value)

private fun g(value: Int): String = groupThousands(value.toString())
