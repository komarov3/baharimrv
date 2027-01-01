package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.ui.components.CopyFailure
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.R
import java.time.Instant
import ke.co.baharilink.baharimrv.data.local.EvidenceEntity
import ke.co.baharilink.baharimrv.data.local.EvidenceUploadState
import ke.co.baharilink.baharimrv.data.local.MonitoringRecordEntity
import ke.co.baharilink.baharimrv.data.local.LEGACY_ATTESTED_STATEMENT
import ke.co.baharilink.baharimrv.data.local.SyncState
import ke.co.baharilink.baharimrv.data.remote.MonitoringRecordViewDto
import ke.co.baharilink.baharimrv.data.remote.SyncResultDto
import kotlinx.coroutines.CancellationException

const val SYNC_MAX_BATCH = SyncPayloadFactory.MAX_BATCH
const val SYNC_MAX_CHUNKS_PER_RUN = 5
const val EVIDENCE_UPLOAD_LIMIT_PER_RUN = 25
private const val MAX_ERROR_TEXT = 300

fun safeSyncErrorText(value: String?): String? =
    value?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_ERROR_TEXT)

// ── Pending selection and batch planning ───────────────────────────────────

fun isAutoSyncCandidate(record: MonitoringRecordEntity): Boolean =
    record.syncState == SyncState.ON_DEVICE ||
        (record.syncState == SyncState.SYNC_FAILED && record.retryableFailure)

fun isStrandedUploading(record: MonitoringRecordEntity): Boolean =
    record.syncState == SyncState.UPLOADING

data class SyncBatchPlan<T>(
    val batches: List<List<T>>,
    val selectedCount: Int,
    val remainingCount: Int,
)

fun planSyncBatches(
    pending: List<MonitoringRecordEntity>,
    maxBatch: Int = SYNC_MAX_BATCH,
    maxChunks: Int = SYNC_MAX_CHUNKS_PER_RUN,
): SyncBatchPlan<MonitoringRecordEntity> {
    if (!(maxBatch > 0)) throw CopyFailure(UiText(R.string.sync_err_max_batch))
    if (!(maxChunks > 0)) throw CopyFailure(UiText(R.string.sync_err_max_chunks))
    val ordered = pending.distinctBy { it.clientId }.sortedBy { it.clientId }
    val allChunks = ordered.chunked(maxBatch)
    val batches = allChunks.take(maxChunks)
    val selectedCount = batches.sumOf { it.size }
    return SyncBatchPlan(
        batches = batches,
        selectedCount = selectedCount,
        remainingCount = ordered.size - selectedCount,
    )
}

// ── Per-item and whole-batch sync result mapping ───────────────────────────

enum class SyncItemCategory { ACCEPTED, CONFLICT, RETRYABLE_FAILURE, PERMANENT_FAILURE }

data class SyncItemDecision(val record: MonitoringRecordEntity, val category: SyncItemCategory)

fun parseServerReceiptEpochMs(serverReceiptTime: String?, fallbackEpochMs: Long): Long =
    serverReceiptTime?.let { raw -> runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull() }
        ?: fallbackEpochMs

/**
 * The sentences the sync layer stores when a record failed and the server gave nothing usable. Built by
 * the repository from the language picked now (the pure layer has no Resources), so the wording lives in
 * `strings.xml` and this file keeps only the policy.
 */
data class SyncCopy(
    val noServerResult: String,
    val conflictFallback: String,
    val serverRejected: String,
    val offline: String,
    val offlineFallback: String,
    val evidenceUnavailable: String,
    val evidenceUploadFailed: String,
    val evidenceHashMismatch: String,
    val blank: String,
    val unsupportedState: (String) -> String,
    val httpFailed: (Int, String) -> String,
)

fun applySyncItemResult(
    current: MonitoringRecordEntity,
    result: SyncResultDto?,
    copy: SyncCopy,
    nowEpochMs: Long,
): SyncItemDecision {
    if (result == null) {
        return SyncItemDecision(
            current.copy(
                syncState = SyncState.SYNC_FAILED,
                retryableFailure = true,
                lastError = copy.noServerResult,
                updatedAtEpochMs = nowEpochMs,
            ),
            SyncItemCategory.RETRYABLE_FAILURE,
        )
    }

    val messageOrFallback: (String) -> String = { fallback ->
        safeSyncErrorText(result.error) ?: fallback
    }

    return when (result.status.trim().lowercase()) {
        "sync_conflict" -> SyncItemDecision(
            current.copy(
                serverId = null, // never attach local media to a conflicting server version
                syncState = SyncState.SYNC_CONFLICT,
                retryableFailure = false,
                lastError = safeSyncErrorText(result.conflict?.detail ?: result.error)
                    ?: copy.conflictFallback,
                updatedAtEpochMs = nowEpochMs,
            ),
            SyncItemCategory.CONFLICT,
        )

        "failed" -> SyncItemDecision(
            current.copy(
                syncState = SyncState.SYNC_FAILED,
                retryableFailure = false,
                lastError = messageOrFallback(copy.serverRejected),
                updatedAtEpochMs = nowEpochMs,
            ),
            SyncItemCategory.PERMANENT_FAILURE,
        )

        else -> {
            val mapped = syncStateFromServer(result.status)
            if (mapped == null || mapped == SyncState.SYNC_FAILED || mapped == SyncState.SYNC_CONFLICT) {
                SyncItemDecision(
                    current.copy(
                        syncState = SyncState.SYNC_FAILED,
                        retryableFailure = true,
                        lastError = copy.unsupportedState(safeSyncErrorText(result.status) ?: copy.blank),
                        updatedAtEpochMs = nowEpochMs,
                    ),
                    SyncItemCategory.RETRYABLE_FAILURE,
                )
            } else {
                SyncItemDecision(
                    current.copy(
                        serverId = result.monitoringRecordId ?: current.serverId,
                        serverReceiptAtEpochMs = parseServerReceiptEpochMs(
                            result.serverReceiptTime,
                            current.serverReceiptAtEpochMs ?: nowEpochMs,
                        ),
                        syncState = mapped,
                        attestationStatus = if (result.signed) "IDENTITY_SIGNATURE_VERIFIED" else "IDENTITY_SIGNATURE_PENDING",
                        retryableFailure = true,
                        lastError = null,
                        updatedAtEpochMs = nowEpochMs,
                    ),
                    SyncItemCategory.ACCEPTED,
                )
            }
        }
    }
}

enum class BatchHttpAction { RETRY_ON_DEVICE, NON_RETRYABLE_FAILED }

data class BatchHttpDecision(val action: BatchHttpAction, val message: String)

/**
 * Whole-request HTTP policy (distinct from per-item results):
 * - 408/429/5xx and 401/409 reset rows to ON_DEVICE for a bounded retry (never conflict).
 * - 400/403/404/422 are surfaced as non-retryable SYNC_FAILED so invalid config or
 *   role denials do not loop forever. Manual Retry can still re-enable them.
 */
fun batchHttpFailureDecision(httpCode: Int, copy: SyncCopy, bodyMessage: String? = null): BatchHttpDecision {
    val suffix = safeSyncErrorText(bodyMessage)?.let { ": $it" }.orEmpty()
    val baseMessage = copy.httpFailed(httpCode, suffix)
    val retryOnDevice = httpCode == 401 || httpCode == 408 || httpCode == 409 ||
        httpCode == 429 || httpCode >= 500
    return if (retryOnDevice) {
        BatchHttpDecision(BatchHttpAction.RETRY_ON_DEVICE, baseMessage)
    } else {
        BatchHttpDecision(BatchHttpAction.NON_RETRYABLE_FAILED, baseMessage)
    }
}

fun applyBatchHttpFailure(
    records: List<MonitoringRecordEntity>,
    decision: BatchHttpDecision,
    nowEpochMs: Long,
): List<MonitoringRecordEntity> = records.map { current ->
    if (decision.action == BatchHttpAction.RETRY_ON_DEVICE) {
        current.copy(
            syncState = SyncState.ON_DEVICE,
            retryableFailure = true,
            lastError = decision.message,
            updatedAtEpochMs = nowEpochMs,
        )
    } else {
        current.copy(
            syncState = SyncState.SYNC_FAILED,
            retryableFailure = false,
            lastError = decision.message,
            updatedAtEpochMs = nowEpochMs,
        )
    }
}

fun applyNetworkFailure(
    records: List<MonitoringRecordEntity>,
    copy: SyncCopy,
    nowEpochMs: Long,
    message: String = copy.offline,
): List<MonitoringRecordEntity> = records.map { current ->
    current.copy(
        syncState = SyncState.ON_DEVICE,
        retryableFailure = true,
        lastError = safeSyncErrorText(message) ?: copy.offlineFallback,
        updatedAtEpochMs = nowEpochMs,
    )
}

// ── Evidence upload planning and error handling ────────────────────────────

data class EvidenceUploadStats(
    val attempted: Int = 0,
    val uploaded: Int = 0,
    val failedRetryable: Int = 0,
    val failedPermanent: Int = 0,
)

fun isEvidenceHttpRetryable(code: Int): Boolean = code == 408 || code == 429 || code >= 500

fun isEvidenceEligibleForRecord(record: MonitoringRecordEntity?): Boolean =
    record != null && !record.serverId.isNullOrBlank() && record.syncState != SyncState.SYNC_CONFLICT

sealed class EvidenceAttemptResult {
    data class Success(val serverId: String, val sha256: String) : EvidenceAttemptResult()
    data class Failure(val message: String, val retryable: Boolean) : EvidenceAttemptResult()
}

data class EvidenceUploadTarget(val serverRecordId: String)

/**
 * Pure orchestration over injected callbacks so evidence retry, error persistence,
 * conflict exclusion, and continuation after one failed file are unit-testable.
 */
class EvidenceSyncRunner(
    private val loadCandidates: suspend (limit: Int) -> List<EvidenceEntity>,
    private val targetForRecord: suspend (recordClientId: String) -> EvidenceUploadTarget?,
    private val localFileProblem: (EvidenceEntity) -> String?,
    private val markUploading: suspend (String) -> Unit,
    private val markUploaded: suspend (String, String) -> Unit,
    private val markFailed: suspend (clientId: String, lastError: String, retryable: Boolean) -> Unit,
    private val copy: SyncCopy,
    private val upload: suspend (EvidenceEntity, EvidenceUploadTarget) -> EvidenceAttemptResult,
) {
    suspend fun runOnce(limit: Int = EVIDENCE_UPLOAD_LIMIT_PER_RUN): EvidenceUploadStats {
        var attempted = 0
        var uploaded = 0
        var failedRetryable = 0
        var failedPermanent = 0

        val candidates = loadCandidates(limit)
        for (item in candidates) {
            val target = targetForRecord(item.recordClientId) ?: continue
            val localProblem = localFileProblem(item)
            if (localProblem != null) {
                markFailed(item.clientId, safeSyncErrorText(localProblem) ?: copy.evidenceUnavailable, false)
                continue
            }

            attempted++
            markUploading(item.clientId)
            val result = try {
                upload(item, target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                EvidenceAttemptResult.Failure(
                    message = safeSyncErrorText(error.message) ?: copy.evidenceUploadFailed,
                    retryable = true,
                )
            }

            when (result) {
                is EvidenceAttemptResult.Success -> {
                    if (result.sha256.isBlank() || result.sha256.equals(item.sha256, ignoreCase = true)) {
                        markUploaded(item.clientId, result.serverId)
                        uploaded++
                    } else {
                        markFailed(item.clientId, copy.evidenceHashMismatch, false)
                        failedPermanent++
                    }
                }

                is EvidenceAttemptResult.Failure -> {
                    val message = safeSyncErrorText(result.message) ?: copy.evidenceUploadFailed
                    markFailed(item.clientId, message, result.retryable)
                    if (result.retryable) failedRetryable++ else failedPermanent++
                }
            }
        }

        return EvidenceUploadStats(attempted, uploaded, failedRetryable, failedPermanent)
    }
}

enum class SyncOutcomeKind { EMPTY, SUCCESS, RETRY, FAILURE }

fun resolveSyncOutcomeKind(
    processedAnyRecord: Boolean,
    sawRecordRetry: Boolean,
    sawNonRetryableFailure: Boolean,
    evidenceStats: EvidenceUploadStats,
): SyncOutcomeKind = when {
    sawRecordRetry || evidenceStats.failedRetryable > 0 -> SyncOutcomeKind.RETRY
    sawNonRetryableFailure || evidenceStats.failedPermanent > 0 -> SyncOutcomeKind.FAILURE
    processedAnyRecord || evidenceStats.attempted > 0 -> SyncOutcomeKind.SUCCESS
    else -> SyncOutcomeKind.EMPTY
}

// ── Draft copy for conflict resubmission ───────────────────────────────────

fun canCopyAsNewDraft(state: SyncState): Boolean =
    state == SyncState.SYNC_CONFLICT || state == SyncState.SYNC_FAILED

fun canDiscardLocalDraft(state: SyncState): Boolean =
    state == SyncState.ON_DEVICE || state == SyncState.SYNC_FAILED || state == SyncState.SYNC_CONFLICT

data class DraftCopyEvidenceFile(
    val sourceEvidenceId: String,
    val newEvidenceId: String,
    val localUri: String,
    val sizeBytes: Long,
    val sha256: String,
)

fun buildDraftCopy(
    original: MonitoringRecordEntity,
    oldEvidence: List<EvidenceEntity>,
    newRecordClientId: String,
    files: List<DraftCopyEvidenceFile>,
    nowEpochMs: Long,
): Pair<MonitoringRecordEntity, List<EvidenceEntity>> {
    if (!(canCopyAsNewDraft(original.syncState))) throw CopyFailure(UiText(R.string.draft_err_state))
    if (!(newRecordClientId != original.clientId)) throw CopyFailure(UiText(R.string.draft_err_record_id))
    val filesBySource = files.associateBy { it.sourceEvidenceId }
    if (!(filesBySource.size == oldEvidence.size && oldEvidence.all { filesBySource.containsKey(it.clientId) })) {
        throw CopyFailure(UiText(R.string.draft_err_evidence_mapped))
    }

    val newEvidence = oldEvidence.map { old ->
        val file = filesBySource.getValue(old.clientId)
        if (!(file.newEvidenceId != old.clientId)) throw CopyFailure(UiText(R.string.draft_err_evidence_id))
        old.copy(
            clientId = file.newEvidenceId,
            serverId = null,
            recordClientId = newRecordClientId,
            localUri = file.localUri,
            sizeBytes = file.sizeBytes,
            sha256 = file.sha256,
            uploadState = EvidenceUploadState.PENDING,
            lastError = null,
            uploadRetryable = true,
        )
    }

    val unsignedDraft = original.copy(
        clientId = newRecordClientId,
        serverId = null,
        serverReceiptAtEpochMs = null,
        syncState = SyncState.ON_DEVICE,
        contentCommitment = "",
        attestationStatus = "IDENTITY_SIGNATURE_PENDING",
        syncAttempts = 0,
        lastError = null,
        retryableFailure = true,
        identityDid = null,
        attestationSignature = null, // signature bound the old clientId; sign the new draft afresh
        createdAtEpochMs = nowEpochMs,
        updatedAtEpochMs = nowEpochMs,
    )
    val draft = unsignedDraft.copy(
        contentCommitment = CanonicalMonitoring.commitment(unsignedDraft, newEvidence),
    )
    return draft to newEvidence
}

// ── Server-submitted history merge ─────────────────────────────────────────

data class ServerHistoryMerge(
    val updates: List<MonitoringRecordEntity>,
    val inserts: List<MonitoringRecordEntity>,
)

/**
 * - Conflict rows are never touched.
 * - Existing local rows whose clientId is already on the server and still have no
 *   serverId adopt the server's ID, receipt time and server sync status (saved local
 *   drafts are immutable, so a matching clientId is a lost-ack retry, not an edit).
 * - Missing server rows are inserted only when they belong to the current user.
 */
fun mergeServerHistoryRows(
    existing: List<MonitoringRecordEntity>,
    remote: List<MonitoringRecordViewDto>,
    currentUserId: String?,
    projectId: String,
    activityId: String,
    nowEpochMs: Long,
    plotIdByActivityId: Map<String, String> = emptyMap(),
): ServerHistoryMerge {
    val existingByClientId = existing.associateBy { it.clientId }
    val knownServerIds = existing.mapNotNull { it.serverId }.toMutableSet()
    val updates = mutableListOf<MonitoringRecordEntity>()
    val inserts = mutableListOf<MonitoringRecordEntity>()
    val seenClientIds = mutableSetOf<String>()

    for (dto in remote) {
        val clientId = dto.clientId?.takeIf { it.isNotBlank() } ?: continue
        if (!seenClientIds.add(clientId)) continue
        val local = existingByClientId[clientId]
        if (local != null) {
            if (local.syncState != SyncState.SYNC_CONFLICT &&
                local.serverId == null &&
                !dto.id.isNullOrBlank() &&
                dto.id !in knownServerIds
            ) {
                val mapped = syncStateFromServer(dto.syncStatus ?: "submitted") ?: SyncState.SUBMITTED
                val receipt = parseServerReceiptEpochMs(
                    dto.serverReceiptTime,
                    local.serverReceiptAtEpochMs ?: nowEpochMs,
                )
                updates.add(
                    local.copy(
                        serverId = dto.id,
                        syncState = mapped,
                        serverReceiptAtEpochMs = receipt,
                        attestationStatus = if (dto.signed) "IDENTITY_SIGNATURE_VERIFIED" else local.attestationStatus,
                        lastError = null,
                        updatedAtEpochMs = nowEpochMs,
                    ),
                )
                knownServerIds.add(dto.id)
            }
        } else if (currentUserId != null && dto.monitorId == currentUserId && !dto.id.isNullOrBlank() && dto.id !in knownServerIds) {
            val receipt = parseServerReceiptEpochMs(dto.serverReceiptTime, nowEpochMs)
            val deviceTime = dto.deviceTimestamp?.let { raw ->
                runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
            } ?: receipt
            inserts.add(
                MonitoringRecordEntity(
                    clientId = clientId,
                    // The server row was only accepted because its monitor is the signed-in one.
                    userId = currentUserId,
                    serverId = dto.id,
                    projectId = projectId,
                    plotId = plotIdByActivityId[activityId].orEmpty(),
                    activityId = activityId,
                    latitude = dto.latitude,
                    longitude = dto.longitude,
                    gpsAccuracyMeters = dto.gpsAccuracyMeters,
                    plantedCount = dto.plantedCount,
                    aliveCount = dto.aliveCount,
                    averageHeightMeters = dto.averageHeightMetres.toDoubleOrNull() ?: 0.0,
                    species = dto.species,
                    deviceCapturedAtEpochMs = deviceTime,
                    serverReceiptAtEpochMs = receipt,
                    methodologyVersion = dto.methodologyVersion,
                    schemaVersion = 1,
                    syncState = syncStateFromServer(dto.syncStatus ?: "submitted") ?: SyncState.SUBMITTED,
                    contentCommitment = dto.contentCommitment ?: "",
                    attestationStatus = if (dto.signed) "IDENTITY_SIGNATURE_VERIFIED" else "IDENTITY_SIGNATURE_PENDING",
                    observations = dto.observations ?: "",
                    coordinateSource = normalizeCoordinateSource(dto.coordinateSource),
                    locationMocked = dto.locationMocked,
                    // The server's own words for this record, when it sent any: if the row is ever
                    // re-queued, the commitment it computes has to be the one already published.
                    attestedStatement = dto.attestationStatement?.takeIf { it.isNotBlank() }
                        ?: LEGACY_ATTESTED_STATEMENT,
                    createdAtEpochMs = receipt,
                    updatedAtEpochMs = nowEpochMs,
                ),
            )
            knownServerIds.add(dto.id)
        }
    }
    return ServerHistoryMerge(updates = updates, inserts = inserts)
}
