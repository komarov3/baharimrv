package ke.co.baharilink.baharimrv.domain

enum class HeaderChipTone { POSITIVE, WARNING, ERROR, NEUTRAL }

data class SyncHeaderSummary(val text: String, val tone: HeaderChipTone)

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
        text = if (failedCount > 0) "$conflictCount conflicts · $failedCount failed" else "$conflictCount conflict${if (conflictCount == 1) "" else "s"}",
        tone = HeaderChipTone.ERROR,
    )
    failedCount > 0 -> SyncHeaderSummary("$failedCount failed", HeaderChipTone.WARNING)
    pendingCount > 0 -> SyncHeaderSummary("$pendingCount queued", HeaderChipTone.WARNING)
    pendingEvidenceCount > 0 -> SyncHeaderSummary("$pendingEvidenceCount uploads pending", HeaderChipTone.WARNING)
    failedEvidenceCount > 0 -> SyncHeaderSummary("$failedEvidenceCount uploads failed", HeaderChipTone.WARNING)
    else -> SyncHeaderSummary("Synced", HeaderChipTone.POSITIVE)
}
