package ke.co.baharilink.baharimrv.data.repository

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.google.gson.JsonParser
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import ke.co.baharilink.baharimrv.data.local.BahariMrvDatabase
import ke.co.baharilink.baharimrv.data.local.EvidenceDao
import ke.co.baharilink.baharimrv.data.local.EvidenceEntity
import ke.co.baharilink.baharimrv.data.local.EvidenceKind
import ke.co.baharilink.baharimrv.data.local.MonitoringDao
import ke.co.baharilink.baharimrv.data.local.MonitoringRecordEntity
import ke.co.baharilink.baharimrv.data.local.MonitoringWithEvidence
import ke.co.baharilink.baharimrv.data.local.SyncState
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.data.remote.EvidenceUploadResponse
import ke.co.baharilink.baharimrv.domain.CanonicalMonitoring
import ke.co.baharilink.baharimrv.domain.EVIDENCE_UPLOAD_LIMIT_PER_RUN
import ke.co.baharilink.baharimrv.domain.EvidenceAttemptResult
import ke.co.baharilink.baharimrv.domain.EvidenceSyncRunner
import ke.co.baharilink.baharimrv.domain.EvidenceUploadStats
import ke.co.baharilink.baharimrv.domain.EvidenceUploadTarget
import ke.co.baharilink.baharimrv.domain.SyncOutcomeKind
import ke.co.baharilink.baharimrv.domain.SyncPayloadFactory
import ke.co.baharilink.baharimrv.domain.VALID_COORDINATE_SOURCES
import ke.co.baharilink.baharimrv.domain.applyBatchHttpFailure
import ke.co.baharilink.baharimrv.domain.applyNetworkFailure
import ke.co.baharilink.baharimrv.domain.applySyncItemResult
import ke.co.baharilink.baharimrv.domain.batchHttpFailureDecision
import ke.co.baharilink.baharimrv.domain.buildDraftCopy
import ke.co.baharilink.baharimrv.domain.canCopyAsNewDraft
import ke.co.baharilink.baharimrv.domain.canDiscardLocalDraft
import ke.co.baharilink.baharimrv.domain.deviceTimestamp
import ke.co.baharilink.baharimrv.domain.isAutoSyncCandidate
import ke.co.baharilink.baharimrv.domain.isEvidenceEligibleForRecord
import ke.co.baharilink.baharimrv.domain.isEvidenceHttpRetryable
import ke.co.baharilink.baharimrv.domain.mergeServerHistoryRows
import ke.co.baharilink.baharimrv.domain.normalizeCoordinateSource
import ke.co.baharilink.baharimrv.domain.planSyncBatches
import ke.co.baharilink.baharimrv.domain.resolveSyncOutcomeKind
import ke.co.baharilink.baharimrv.domain.safeSyncErrorText
import ke.co.baharilink.baharimrv.domain.toSyncRecord
import ke.co.baharilink.baharimrv.sync.SyncScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException

data class CaptureInput(
    val projectId: String,
    val plotId: String,
    val activityId: String,
    val latitude: Double,
    val longitude: Double,
    val gpsAccuracyMeters: Double,
    val plantedCount: Int,
    val aliveCount: Int,
    val averageHeightMeters: Double,
    val species: String,
    val methodologyVersion: String,
    val attested: Boolean,
    val observations: String = "",
    val coordinateSource: String = "unrecorded",
)

data class EvidenceSelection(
    val uri: Uri,
    val kind: EvidenceKind,
    val originalFileName: String,
    val mimeType: String,
    val capturedAtEpochMs: Long,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val transcription: String? = null,
)

enum class SyncRunResult { EMPTY, SUCCESS, RETRY, FAILURE }

typealias SyncOutcome = SyncRunResult

data class SyncRunSummary(
    val outcome: SyncRunResult,
    val processedChunks: Int,
    val remainingRecords: Int,
    val evidence: EvidenceUploadStats,
    val hasRetryableWork: Boolean,
)

@Singleton
class MonitoringRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: BahariMrvDatabase,
    private val monitoringDao: MonitoringDao,
    private val evidenceDao: EvidenceDao,
    private val api: BahariMrvApi,
    private val scheduler: SyncScheduler,
) {
    val records: Flow<List<MonitoringWithEvidence>> = monitoringDao.observeAll()
    val pendingCount: Flow<Int> = monitoringDao.observePendingCount()
    val conflictCount: Flow<Int> = monitoringDao.observeConflictCount()
    val failedCount: Flow<Int> = monitoringDao.observeFailedCount()
    val pendingEvidenceCount: Flow<Int> = evidenceDao.observePendingUploadCount()
    val failedEvidenceCount: Flow<Int> = evidenceDao.observeFailedEvidenceCount()

    /** Detailed stats for the most recent `syncPending()` run (used by SyncWorker). */
    @Volatile
    var lastSyncSummary: SyncRunSummary? = null
        private set

    // ── Remote lookups for dropdowns ──────────────────────────────────────────
    suspend fun projects()                        = api.projects().rows
    suspend fun methodologies()                   = api.methodologies().items
    suspend fun dashboard(projectId: String)      = api.dashboard(projectId)
    suspend fun activities(projectId: String)     = api.activities(projectId).items

    suspend fun saveCapture(input: CaptureInput, selections: List<EvidenceSelection>): String = withContext(Dispatchers.IO) {
        validate(input)
        val now = System.currentTimeMillis()
        val clientId = UUID.randomUUID().toString()
        try {
            val evidence = selections.map { selection -> importEvidence(clientId, selection) }
            val unsignedRecord = MonitoringRecordEntity(
                clientId = clientId,
                projectId = input.projectId.trim(),
                plotId = input.plotId.trim(),
                activityId = input.activityId.trim(),
                latitude = input.latitude,
                longitude = input.longitude,
                gpsAccuracyMeters = input.gpsAccuracyMeters,
                plantedCount = input.plantedCount,
                aliveCount = input.aliveCount,
                averageHeightMeters = input.averageHeightMeters,
                species = input.species.trim(),
                deviceCapturedAtEpochMs = now,
                methodologyVersion = input.methodologyVersion.trim(),
                schemaVersion = SCHEMA_VERSION,
                contentCommitment = "",
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
                observations = input.observations,
                coordinateSource = normalizeCoordinateSource(input.coordinateSource),
            )
            val record = unsignedRecord.copy(
                contentCommitment = CanonicalMonitoring.commitment(unsignedRecord, evidence),
            )
            database.withTransaction {
                monitoringDao.insert(record)
                if (evidence.isNotEmpty()) evidenceDao.insertAll(evidence)
            }
            scheduler.schedule()
            clientId
        } catch (error: Exception) {
            runCatching { File(context.filesDir, "evidence/$clientId").deleteRecursively() }
            throw error
        }
    }

    suspend fun syncPending(): SyncRunResult = withContext(Dispatchers.IO) {
        syncMutex.withLock { runSyncLocked() }
    }

    private suspend fun runSyncLocked(): SyncRunResult {
        val startNow = System.currentTimeMillis()
        // Recover rows stranded by process death or a stopped worker before selecting work.
        monitoringDao.resetStrandedUploading(startNow)
        evidenceDao.resetStrandedUploading()

        val pending = monitoringDao.pendingRecords().filter(::isAutoSyncCandidate)
        val plan = planSyncBatches(pending)
        var sawRecordRetry = false
        var sawNonRetryableFailure = false
        var processedAnyRecord = false

        for (batch in plan.batches) {
            val ids = batch.map { it.clientId }
            if (ids.isEmpty()) continue
            val now = System.currentTimeMillis()
            monitoringDao.markUploading(ids, now)
            val items = ids.mapNotNull { monitoringDao.get(it) }
            if (items.isEmpty()) continue

            // Best-effort server-issued attestation before sync. A signing failure
            // (offline, provisioning pending, HTTP error) never blocks sync.
            val toSend = items.map { item ->
                if (!item.record.attestationSignature.isNullOrBlank()) {
                    item
                } else {
                    try {
                        val signed = api.signAttestation(item.toSyncRecord())
                        if (signed.signature.isNotBlank()) {
                            val updated = item.record.copy(
                                identityDid = signed.identityDid.ifBlank { item.record.identityDid },
                                attestationSignature = signed.signature,
                                updatedAtEpochMs = System.currentTimeMillis(),
                            )
                            monitoringDao.update(updated)
                            item.copy(record = updated)
                        } else {
                            item
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        item
                    }
                }
            }

            try {
                val response = api.syncBatch(SyncPayloadFactory.create(toSend))
                processedAnyRecord = true
                val resultsByClientId = response.results.associateBy { it.clientId }
                val receiptNow = System.currentTimeMillis()
                for (sent in toSend) {
                    val decision = applySyncItemResult(
                        current = sent.record,
                        result = resultsByClientId[sent.record.clientId],
                        nowEpochMs = receiptNow,
                    )
                    monitoringDao.update(decision.record)
                    when (decision.category) {
                        ke.co.baharilink.baharimrv.domain.SyncItemCategory.RETRYABLE_FAILURE -> sawRecordRetry = true
                        ke.co.baharilink.baharimrv.domain.SyncItemCategory.PERMANENT_FAILURE -> sawNonRetryableFailure = true
                        else -> Unit
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: HttpException) {
                val bodyText = runCatching { error.response()?.errorBody()?.string() }.getOrNull()
                val decision = batchHttpFailureDecision(error.code(), extractHttpErrorMessage(bodyText))
                val failedUpdates = applyBatchHttpFailure(toSend.map { it.record }, decision, System.currentTimeMillis())
                failedUpdates.forEach { monitoringDao.update(it) }
                processedAnyRecord = true
                if (decision.action == ke.co.baharilink.baharimrv.domain.BatchHttpAction.RETRY_ON_DEVICE) {
                    sawRecordRetry = true
                } else {
                    sawNonRetryableFailure = true
                }
            } catch (io: IOException) {
                val failedUpdates = applyNetworkFailure(
                    records = toSend.map { it.record },
                    nowEpochMs = System.currentTimeMillis(),
                )
                failedUpdates.forEach { monitoringDao.update(it) }
                sawRecordRetry = true
                break // no network: further chunks in this run would only burn timeouts
            } catch (unexpected: Exception) {
                val message = safeSyncErrorText(unexpected.message) ?: "Unexpected sync error; retrying"
                val failedUpdates = applyNetworkFailure(
                    records = toSend.map { it.record },
                    message = message,
                    nowEpochMs = System.currentTimeMillis(),
                )
                failedUpdates.forEach { monitoringDao.update(it) }
                sawRecordRetry = true
            }
        }

        // Media upload always runs — even with zero pending monitoring records.
        val evidenceStats = try {
            uploadPendingEvidenceStats(EVIDENCE_UPLOAD_LIMIT_PER_RUN)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            EvidenceUploadStats(failedRetryable = 1)
        }

        val outcomeKind = resolveSyncOutcomeKind(
            processedAnyRecord = processedAnyRecord,
            sawRecordRetry = sawRecordRetry,
            sawNonRetryableFailure = sawNonRetryableFailure,
            evidenceStats = evidenceStats,
        )
        val outcome = outcomeKind.toSyncRunResult()
        val remainingRecords = plan.remainingCount
        lastSyncSummary = SyncRunSummary(
            outcome = outcome,
            processedChunks = plan.batches.size,
            remainingRecords = remainingRecords,
            evidence = evidenceStats,
            hasRetryableWork = outcome == SyncRunResult.RETRY || remainingRecords > 0,
        )
        if (remainingRecords > 0) {
            runCatching { scheduler.schedule() }
        }
        return outcome
    }

    /**
     * Media streams only after the server accepted this exact record version.
     * Retries failed items individually, persists a readable lastError and never
     * aborts remaining files when one upload fails.
     */
    suspend fun uploadPendingEvidence(limit: Int = EVIDENCE_UPLOAD_LIMIT_PER_RUN): Int =
        uploadPendingEvidenceStats(limit).uploaded

    suspend fun uploadPendingEvidenceStats(limit: Int = EVIDENCE_UPLOAD_LIMIT_PER_RUN): EvidenceUploadStats =
        withContext(Dispatchers.IO) {
            val runner = EvidenceSyncRunner(
                loadCandidates = { pageSize -> evidenceDao.pendingUploads(pageSize.coerceIn(1, 50)) },
                targetForRecord = { recordClientId ->
                    val parent = monitoringDao.getRecord(recordClientId)
                    val serverId = parent?.serverId
                    if (isEvidenceEligibleForRecord(parent) && !serverId.isNullOrBlank()) {
                        EvidenceUploadTarget(serverId)
                    } else {
                        null
                    }
                },
                localFileProblem = ::localEvidenceProblem,
                markUploading = { evidenceDao.markUploading(it) },
                markUploaded = { clientId, serverId -> evidenceDao.markUploaded(clientId, serverId) },
                markFailed = { clientId, message, retryable -> evidenceDao.markFailed(clientId, message, retryable) },
                upload = { item, target -> performEvidenceUpload(item, target.serverRecordId) },
            )
            runner.runOnce(limit)
        }

    private suspend fun performEvidenceUpload(item: EvidenceEntity, serverRecordId: String): EvidenceAttemptResult {
        val file = localFileFor(item) ?: return EvidenceAttemptResult.Failure("Local evidence file is missing", false)
        val body = MultipartBody.Part.createFormData(
            "file",
            item.originalFileName,
            file.asRequestBody(item.mimeType.toMediaTypeOrNull()),
        )
        val textMedia = "text/plain".toMediaTypeOrNull()
        return try {
            val response: EvidenceUploadResponse = api.uploadEvidence(
                monitoringRecordId = serverRecordId,
                file = body,
                kind = item.kind.name.lowercase().toRequestBody(textMedia),
                sha256 = item.sha256.toRequestBody(textMedia),
                capturedAt = deviceTimestamp(item.capturedAtEpochMs).toRequestBody(textMedia),
                latitude = item.latitude?.toString()?.toRequestBody(textMedia),
                longitude = item.longitude?.toString()?.toRequestBody(textMedia),
                transcription = item.transcription?.takeIf { it.isNotBlank() }?.toRequestBody(textMedia),
            )
            EvidenceAttemptResult.Success(response.id, response.sha256)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: HttpException) {
            val bodyText = runCatching { error.response()?.errorBody()?.string() }.getOrNull()
            val detail = extractHttpErrorMessage(bodyText)?.let { ": $it" }.orEmpty()
            EvidenceAttemptResult.Failure(
                message = "Evidence upload failed (HTTP ${error.code()})$detail",
                retryable = isEvidenceHttpRetryable(error.code()),
            )
        } catch (io: IOException) {
            EvidenceAttemptResult.Failure("Evidence upload paused: no network connection", retryable = true)
        } catch (unexpected: Exception) {
            EvidenceAttemptResult.Failure(
                message = safeSyncErrorText(unexpected.message) ?: "Unexpected evidence upload error",
                retryable = false,
            )
        }
    }

    private fun localEvidenceProblem(item: EvidenceEntity): String? {
        val file = localFileFor(item) ?: return "Local evidence file is missing"
        if (!file.isFile) return "Local evidence file is missing"
        if (item.sizeBytes <= 0L || file.length() != item.sizeBytes) {
            return "Local evidence size differs from the saved hash manifest"
        }
        val digest = sha256Of(file)
        if (!digest.equals(item.sha256, ignoreCase = true)) {
            return "Local evidence sha256 differs from the recorded hash"
        }
        return null
    }

    private fun localFileFor(item: EvidenceEntity): File? {
        val uri = runCatching { Uri.parse(item.localUri) }.getOrNull()
        val path = when {
            uri != null && uri.scheme == "file" -> uri.path
            uri != null && uri.scheme == null -> item.localUri
            else -> null
        } ?: return null
        return File(path)
    }

    fun scheduleSync() = scheduler.schedule()

    suspend fun retryRecord(clientId: String) = withContext(Dispatchers.IO) {
        monitoringDao.enableRetry(listOf(clientId), System.currentTimeMillis())
        evidenceDao.retryFailedForRecord(clientId)
        scheduler.schedule()
    }

    /**
     * Copies an unsynced failed/conflicted record and its media bytes into a fresh
     * local draft with a new clientId and new evidence clientIds. The original is
     * kept until the user explicitly discards it.
     */
    suspend fun copyAsNewDraft(clientId: String): String = withContext(Dispatchers.IO) {
        val original = monitoringDao.get(clientId)
            ?: throw IllegalArgumentException("Local record was not found")
        require(canCopyAsNewDraft(original.record.syncState)) {
            "Only failed or conflicted records can be resubmitted as a new draft"
        }
        val newRecordId = UUID.randomUUID().toString()
        val targetDir = File(context.filesDir, "evidence/$newRecordId").apply { mkdirs() }
        try {
            val seeds = original.evidence.map { old ->
                val source = localFileFor(old) ?: throw IOException("Original evidence file is missing")
                if (!source.isFile) throw IOException("Original evidence file is missing")
                val newEvidenceId = UUID.randomUUID().toString()
                val destination = File(targetDir, newEvidenceId)
                val digest = MessageDigest.getInstance("SHA-256")
                var copied = 0L
                source.inputStream().buffered().use { input ->
                    destination.outputStream().buffered().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            copied += count
                        }
                    }
                }
                require(copied > 0L) { "Evidence files cannot be empty" }
                ke.co.baharilink.baharimrv.domain.DraftCopyEvidenceFile(
                    sourceEvidenceId = old.clientId,
                    newEvidenceId = newEvidenceId,
                    localUri = Uri.fromFile(destination).toString(),
                    sizeBytes = copied,
                    sha256 = digest.digest().joinToString("") { "%02x".format(it) },
                )
            }
            val (newRecord, newEvidence) = buildDraftCopy(
                original = original.record,
                oldEvidence = original.evidence,
                newRecordClientId = newRecordId,
                files = seeds,
                nowEpochMs = System.currentTimeMillis(),
            )
            database.withTransaction {
                monitoringDao.insert(newRecord)
                if (newEvidence.isNotEmpty()) evidenceDao.insertAll(newEvidence)
            }
            newRecordId
        } catch (error: Exception) {
            runCatching { targetDir.deleteRecursively() }
            throw error
        }
    }

    /**
     * Deletes local media and the Room row (FK CASCADE deletes evidence rows).
     * Server-accepted states can never be discarded here.
     */
    suspend fun discardUnsyncedDraft(clientId: String): Boolean = withContext(Dispatchers.IO) {
        val existing = monitoringDao.get(clientId) ?: return@withContext false
        require(canDiscardLocalDraft(existing.record.syncState)) {
            "Records already submitted to the server cannot be discarded locally"
        }
        runCatching { File(context.filesDir, "evidence/$clientId").deleteRecursively() }
        monitoringDao.delete(clientId)
        true
    }

    /**
     * Pulls server records for a bounded list of activities and merges them into
     * Room without clobbering conflicts or overwriting rows updated concurrently.
     * Returns true when all requested activity fetches succeeded online.
     */
    suspend fun mergeServerHistory(
        activityIds: List<String>,
        projectId: String,
        currentUserId: String?,
        plotIdByActivityId: Map<String, String> = emptyMap(),
    ): Boolean = withContext(Dispatchers.IO) {
        var allSucceeded = true
        val boundedIds = activityIds.filter { it.isNotBlank() }.distinct().take(MAX_HISTORY_ACTIVITIES)
        for (activityId in boundedIds) {
            val remote = try {
                api.activityMonitoringRecords(activityId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                allSucceeded = false
                continue
            }
            val plan = mergeServerHistoryRows(
                existing = monitoringDao.allRecords(),
                remote = remote,
                currentUserId = currentUserId,
                projectId = projectId,
                activityId = activityId,
                nowEpochMs = System.currentTimeMillis(),
                plotIdByActivityId = plotIdByActivityId,
            )
            if (plan.updates.isEmpty() && plan.inserts.isEmpty()) continue
            database.withTransaction {
                for (proposed in plan.updates) {
                    val current = monitoringDao.getRecord(proposed.clientId) ?: continue
                    if (current.serverId == null && current.syncState != SyncState.SYNC_CONFLICT) {
                        monitoringDao.update(
                            current.copy(
                                serverId = proposed.serverId,
                                syncState = proposed.syncState,
                                serverReceiptAtEpochMs = proposed.serverReceiptAtEpochMs,
                                attestationStatus = proposed.attestationStatus,
                                lastError = null,
                                updatedAtEpochMs = proposed.updatedAtEpochMs,
                            ),
                        )
                    }
                }
                monitoringDao.insertAllIgnore(plan.inserts)
            }
        }
        allSucceeded
    }

    private fun importEvidence(recordId: String, selection: EvidenceSelection): EvidenceEntity {
        val evidenceId = UUID.randomUUID().toString()
        val directory = File(context.filesDir, "evidence/$recordId").apply { mkdirs() }
        val destination = File(directory, evidenceId)
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        context.contentResolver.openInputStream(selection.uri)?.use { input ->
            destination.outputStream().buffered().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                    size += count
                }
            }
        } ?: throw IOException("Evidence could not be opened")
        require(size > 0) { "Evidence files cannot be empty" }
        return EvidenceEntity(
            clientId = evidenceId,
            recordClientId = recordId,
            kind = selection.kind,
            localUri = Uri.fromFile(destination).toString(),
            originalFileName = selection.originalFileName,
            mimeType = selection.mimeType,
            sizeBytes = size,
            sha256 = digest.digest().joinToString("") { "%02x".format(it) },
            capturedAtEpochMs = selection.capturedAtEpochMs,
            latitude = selection.latitude,
            longitude = selection.longitude,
            transcription = selection.transcription?.takeIf { it.isNotBlank() },
        )
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun validate(input: CaptureInput) {
        require(input.attested) { "Confirm the monitor attestation before saving" }
        require(input.projectId.isNotBlank() && input.plotId.isNotBlank() && input.activityId.isNotBlank()) {
            "Project, plot, and activity IDs are required"
        }
        require(input.species.isNotBlank() && input.methodologyVersion.isNotBlank()) {
            "Species and methodology version are required"
        }
        require(input.latitude in -90.0..90.0 && input.longitude in -180.0..180.0) { "Coordinates are out of range" }
        require(input.gpsAccuracyMeters.isFinite() && input.gpsAccuracyMeters > 0) { "Location accuracy must be greater than zero" }
        require(input.plantedCount > 0 && input.aliveCount >= 0 && input.aliveCount <= input.plantedCount) {
            "Alive count must be between zero and the planted count"
        }
        require(input.averageHeightMeters.isFinite() && input.averageHeightMeters > 0) { "Average height must be greater than zero" }
        require(input.observations.length <= MAX_OBSERVATIONS_LENGTH) {
            "Field observations must be $MAX_OBSERVATIONS_LENGTH characters or fewer"
        }
        require(input.coordinateSource.trim().lowercase() in VALID_COORDINATE_SOURCES) {
            "Unsupported coordinate source"
        }
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val MAX_OBSERVATIONS_LENGTH = 4000
        private const val MAX_HISTORY_ACTIVITIES = 10
        // Process-wide lock: manual sync and WorkManager must never run concurrently.
        private val syncMutex = Mutex()
    }
}

private fun SyncOutcomeKind.toSyncRunResult(): SyncRunResult = when (this) {
    SyncOutcomeKind.EMPTY -> SyncRunResult.EMPTY
    SyncOutcomeKind.SUCCESS -> SyncRunResult.SUCCESS
    SyncOutcomeKind.RETRY -> SyncRunResult.RETRY
    SyncOutcomeKind.FAILURE -> SyncRunResult.FAILURE
}

/** Extracts a concise human message from a server error body without throwing. */
internal fun extractHttpErrorMessage(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val fromJson = runCatching {
        val element = JsonParser.parseString(trimmed)
        if (element.isJsonObject) {
            val obj = element.asJsonObject
            for (key in listOf("message", "error", "detail")) {
                val value = obj.get(key)
                if (value != null && value.isJsonPrimitive && value.asJsonPrimitive.isString) {
                    val text = value.asString
                    if (text.isNotBlank()) return@runCatching text
                }
            }
        }
        null
    }.getOrNull()
    return safeSyncErrorText(fromJson ?: if (trimmed.startsWith("<")) null else trimmed)
}
