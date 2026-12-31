package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText

enum class HeaderChipTone { POSITIVE, WARNING, ERROR, NEUTRAL }

data class SyncHeaderSummary(val text: UiText, val tone: HeaderChipTone)

/**
 * Green "Synced" is reserved for a completely clear queue: no pending records,
 * unuploaded/failed evidence, conflicts, or non-retryable failures.
 */
fun syncHeaderSummary(
    pendingCount: Int,
    pendingEvidenceCount: Int,
    conflictCount: Int,
    failedCount: Int,
    failedEvidenceCount: Int = 0,
): SyncHeaderSummary = when {
    conflictCount > 0 -> SyncHeaderSummary(
        text = if (failedCount > 0) UiText(
            R.string.queue_filter_tally,
            listOf(
                conflictCountText(conflictCount),
                UiText(R.string.mon_queue_failed, listOf(failedCount)),
            ),
        ) else conflictCountText(conflictCount),
        tone = HeaderChipTone.ERROR,
    )
    failedCount > 0 -> SyncHeaderSummary(UiText(R.string.mon_queue_failed, listOf(failedCount)),
        HeaderChipTone.WARNING)
    pendingCount > 0 -> SyncHeaderSummary(UiText(R.string.mon_queue_queued, listOf(pendingCount)),
        HeaderChipTone.WARNING)
    pendingEvidenceCount > 0 -> SyncHeaderSummary(
        UiText(R.string.mon_queue_uploads_pending, listOf(pendingEvidenceCount)), HeaderChipTone.WARNING)
    failedEvidenceCount > 0 -> SyncHeaderSummary(
        UiText(R.string.mon_queue_uploads_failed, listOf(failedEvidenceCount)), HeaderChipTone.WARNING)
    else -> SyncHeaderSummary(UiText(R.string.mon_chip_synced), HeaderChipTone.POSITIVE)
}

/** English agrees a count with its noun; Kiswahili prints the same word for one and many. */
private fun conflictCountText(conflictCount: Int): UiText =
    if (conflictCount == 1) UiText(R.string.mon_chip_conflict_one, listOf(conflictCount))
    else UiText(R.string.mon_queue_conflicts, listOf(conflictCount))

