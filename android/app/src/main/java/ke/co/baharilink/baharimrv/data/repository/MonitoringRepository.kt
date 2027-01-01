package ke.co.baharilink.baharimrv.data.repository

import android.content.Context
import android.content.res.Resources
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
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.BahariMrvDatabase
import ke.co.baharilink.baharimrv.data.local.EvidenceDao
import ke.co.baharilink.baharimrv.data.local.EvidenceEntity
import ke.co.baharilink.baharimrv.data.local.EvidenceKind
import ke.co.baharilink.baharimrv.data.local.MonitoringDao
import ke.co.baharilink.baharimrv.data.local.MonitoringRecordEntity
import ke.co.baharilink.baharimrv.data.local.MonitoringWithEvidence
import ke.co.baharilink.baharimrv.data.local.SessionOwner
import ke.co.baharilink.baharimrv.data.local.SyncState
import ke.co.baharilink.baharimrv.data.local.UNOWNED_USER_ID
import ke.co.baharilink.baharimrv.data.local.UserScope
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.data.remote.EvidenceUploadResponse
import ke.co.baharilink.baharimrv.domain.CacheClaim
import ke.co.baharilink.baharimrv.domain.CanonicalMonitoring
import ke.co.baharilink.baharimrv.domain.EVIDENCE_UPLOAD_LIMIT_PER_RUN
import ke.co.baharilink.baharimrv.domain.EvidenceAttemptResult
import ke.co.baharilink.baharimrv.domain.EvidenceSyncRunner
import ke.co.baharilink.baharimrv.domain.EvidenceUploadStats
import ke.co.baharilink.baharimrv.domain.EvidenceUploadTarget
import ke.co.baharilink.baharimrv.domain.SyncCopy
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
import ke.co.baharilink.baharimrv.domain.captureCoordinateAckReasons
import ke.co.baharilink.baharimrv.domain.captureGeometryBoundsError
import ke.co.baharilink.baharimrv.domain.deviceTimestamp
import ke.co.baharilink.baharimrv.domain.isAutoSyncCandidate
import ke.co.baharilink.baharimrv.domain.isEvidenceEligibleForRecord
import ke.co.baharilink.baharimrv.domain.isEvidenceHttpRetryable
import ke.co.baharilink.baharimrv.domain.mergeServerHistoryRows
import ke.co.baharilink.baharimrv.util.LocalePreferences
import ke.co.baharilink.baharimrv.domain.normalizeCoordinateSource
import ke.co.baharilink.baharimrv.domain.planSyncBatches
import ke.co.baharilink.baharimrv.domain.resolveSyncOutcomeKind
import ke.co.baharilink.baharimrv.domain.safeSyncErrorText
import ke.co.baharilink.baharimrv.domain.toSyncRecord
import ke.co.baharilink.baharimrv.sync.SyncScheduler
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.CopyFailure
import ke.co.baharilink.baharimrv.ui.render
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flattenConcat
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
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
    // No default: a caller has to say whether the monitor confirmed a flagged coordinate. A gate that
    // defaults to "not confirmed" would fail closed, but only for captures that happen to be flagged,
    // which is exactly the case a future caller would forget.
    val coordinateAcknowledged: Boolean,
    val observations: String = "",
    val coordinateSource: String = "unrecorded",
    val locationMocked: Boolean = false,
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
    private val sessionOwner: SessionOwner,
    authRepository: AuthRepository,
) {
    init {
        authRepository.localCachePurge = ::purgeUserCache
        authRepository.orphanClaim = ::claimOrphanedCaptures
    }

    /**
     * Drops one account's cached rows and the media bytes only that account could still upload.
     * A null owner is a no-op: the scope column is what separates monitors on a shared handset, so
     * a purge without one would clear every monitor's unsynced work on this device.
     */
    internal suspend fun purgeUserCache(userId: UserScope) {
        if (userId == null) return
        var recordIds: List<String> = emptyList()
        database.withTransaction {
            // Read inside the transaction: a row committed after this list was taken would be
            // deleted here while its bytes stayed on disk with nothing left to name them.
            recordIds = monitoringDao.allRecords(userId).map { it.clientId }
            monitoringDao.deleteForUser(userId)
            evidenceDao.deleteForUser(userId)
        }
        // Media lives in filesDir/evidence/<recordClientId>, which is the same id the row keyed on.
        recordIds.forEach { runCatching { File(context.filesDir, "evidence/$it").deleteRecursively() } }
    }

    private val _recoveredCaptures = MutableStateFlow<CacheClaim?>(null)

    /**
     * The one-shot recovery notice. It lives on the singleton repository rather than a ViewModel so a
     * sign-in that happened on the settings tab is still explained when this screen is next opened,
     * and [acknowledgeRecoveredCaptures] clears it for good.
     */
    val recoveredCaptures: StateFlow<CacheClaim?> = _recoveredCaptures.asStateFlow()

    /**
     * Gives the account that just signed in the captures the v2 to v3 migration left unowned. Both
     * tables move in one transaction, since the queue joins a record to its evidence on the owner
     * matching in both: claiming the record alone would hide its media instead of recovering it.
     *
     * `updatedAtEpochMs` stays untouched — that stamp records sync activity, and a claim is neither
     * an edit to a capture nor a reason to re-upload one. A claim that moved anything does owe a
     * sync: these rows are often the only copy of unsynced field work, and once they belong to an
     * account they leave with it on sign-out, so uploading them is what makes this safe.
     */
    internal suspend fun claimOrphanedCaptures(userId: UserScope) {
        val owner = userId?.takeIf { it.isNotBlank() } ?: return
        var claim = CacheClaim(0, 0)
        database.withTransaction {
            claim = CacheClaim(
                records = monitoringDao.claimUnowned(owner, UNOWNED_USER_ID),
                evidenceFiles = evidenceDao.claimUnowned(owner, UNOWNED_USER_ID),
            )
        }
        if (claim.total > 0) {
            _recoveredCaptures.update { claim }
            scheduler.schedule()
        }
    }

    /** The person has read what was recovered; the banner is not shown again this session. */
    fun acknowledgeRecoveredCaptures() {
        _recoveredCaptures.value = null
    }

    /** The account whose rows a call may touch; null means nobody is signed in, so nothing matches. */
    private suspend fun owner(): UserScope = sessionOwner.currentOwnerId()

    /**
     * Resolves the scope once per emission and re-subscribes when the signed-in user changes,
     * so a shared handset never keeps streaming the previous monitor's rows. The session flow is a
     * StateFlow, which never completes, so each inner query flow must be cancelled when its owner
     * id is superseded rather than simply dropped from the tail.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> scoped(reads: suspend (UserScope) -> Flow<T>): Flow<T> = sessionOwner.session
        .map { it.subject.takeIf { subject -> subject.isNotBlank() } }
        .flatMapLatest { userId -> flow { emit(reads(userId)) } }
        .flattenConcat()

    val records: Flow<List<MonitoringWithEvidence>> = scoped { userId ->
        monitoringDao.observeAll(userId ?: UNOWNED_USER_ID)
    }
    val pendingCount: Flow<Int> = scoped { userId -> monitoringDao.observePendingCount(userId ?: UNOWNED_USER_ID) }
    val conflictCount: Flow<Int> = scoped { userId -> monitoringDao.observeConflictCount(userId ?: UNOWNED_USER_ID) }
    val failedCount: Flow<Int> = scoped { userId -> monitoringDao.observeFailedCount(userId ?: UNOWNED_USER_ID) }
    val pendingEvidenceCount: Flow<Int> = scoped { userId -> evidenceDao.observePendingUploadCount(userId ?: UNOWNED_USER_ID) }
    val failedEvidenceCount: Flow<Int> = scoped { userId -> evidenceDao.observeFailedEvidenceCount(userId ?: UNOWNED_USER_ID) }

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
        val userId = owner() ?: throw CopyFailure(UiText(R.string.repo_err_sign_in_required))
        val now = System.currentTimeMillis()
        val clientId = UUID.randomUUID().toString()
        try {
            val evidence = selections.map { selection -> importEvidence(clientId, userId, selection) }
            val unsignedRecord = MonitoringRecordEntity(
                clientId = clientId,
                userId = userId,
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
                locationMocked = input.locationMocked,
                // Resolved at the moment of the tick, in the language the monitor is reading, and then
                // frozen: later copy changes cannot rewrite what this record claimed. A Swahili monitor's
                // record carries the Swahili sentence and a re-upload stays byte-identical to the
                // commitment computed here.
                attestedStatement = context.getString(R.string.mon_attest_label),
                attestedAtEpochMs = now,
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
        val userId = owner() ?: return SyncRunResult.EMPTY
        // Recover rows stranded by process death or a stopped worker before selecting work.
        monitoringDao.resetStrandedUploading(startNow, userId)
        evidenceDao.resetStrandedUploading(userId)

        val pending = monitoringDao.pendingRecords(userId).filter(::isAutoSyncCandidate)
        val plan = planSyncBatches(pending)
        var sawRecordRetry = false
        var sawNonRetryableFailure = false
        var processedAnyRecord = false

        for (batch in plan.batches) {
            val ids = batch.map { it.clientId }
            if (ids.isEmpty()) continue
            val now = System.currentTimeMillis()
            monitoringDao.markUploading(ids, now, userId)
            val items = ids.mapNotNull { monitoringDao.get(it, userId) }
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

            val copy = syncCopy
            try {
                val response = api.syncBatch(SyncPayloadFactory.create(toSend))
                processedAnyRecord = true
                val resultsByClientId = response.results.associateBy { it.clientId }
                val receiptNow = System.currentTimeMillis()
                for (sent in toSend) {
                    val decision = applySyncItemResult(
                        current = sent.record,
                        result = resultsByClientId[sent.record.clientId],
                        copy = copy,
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
                val decision = batchHttpFailureDecision(error.code(), copy, extractHttpErrorMessage(bodyText))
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
                    copy = copy,
                    nowEpochMs = System.currentTimeMillis(),
                )
                failedUpdates.forEach { monitoringDao.update(it) }
                sawRecordRetry = true
                break // no network: further chunks in this run would only burn timeouts
            } catch (unexpected: Exception) {
                val message = unexpected.syncReason(context.appCopy, R.string.sync_err_unexpected)
                val failedUpdates = applyNetworkFailure(
                    records = toSend.map { it.record },
                    copy = copy,
                    message = message,
                    nowEpochMs = System.currentTimeMillis(),
                )
                failedUpdates.forEach { monitoringDao.update(it) }
                sawRecordRetry = true
            }
        }

        // Media upload always runs — even with zero pending monitoring records.
        val evidenceStats = try {
            uploadPendingEvidenceStats(EVIDENCE_UPLOAD_LIMIT_PER_RUN, userId)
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
    /**
     * The sync layer's own failure sentences, in the language the user has picked. Read at write time:
     * the reason travels with the record into Room, so a later switch cannot re-render rows already stored.
     */
    private val syncCopy: SyncCopy
        get() {
            val res = context.appCopy
            return SyncCopy(
                noServerResult = res.getString(R.string.sync_err_no_result),
                conflictFallback = res.getString(R.string.sync_err_conflict),
                serverRejected = res.getString(R.string.sync_err_rejected),
                offline = res.getString(R.string.sync_err_offline),
                offlineFallback = res.getString(R.string.sync_err_offline_short),
                evidenceUnavailable = res.getString(R.string.sync_err_evidence_unavailable),
                evidenceUploadFailed = res.getString(R.string.sync_err_upload_failed),
                evidenceHashMismatch = res.getString(R.string.sync_err_hash_mismatch),
                blank = res.getString(R.string.sync_err_blank),
                unsupportedState = { state -> res.getString(R.string.sync_err_unsupported_state, state) },
                httpFailed = { code, suffix -> res.getString(R.string.sync_err_http, code, suffix) },
            )
        }

    suspend fun uploadPendingEvidence(limit: Int = EVIDENCE_UPLOAD_LIMIT_PER_RUN): Int =
        uploadPendingEvidenceStats(limit, owner()).uploaded

    suspend fun uploadPendingEvidenceStats(
        limit: Int = EVIDENCE_UPLOAD_LIMIT_PER_RUN,
        userId: UserScope = UNOWNED_USER_ID,
    ): EvidenceUploadStats = withContext(Dispatchers.IO) {
            val copy = syncCopy
            val runner = EvidenceSyncRunner(
                loadCandidates = { pageSize -> evidenceDao.pendingUploads(pageSize.coerceIn(1, 50), userId ?: UNOWNED_USER_ID) },
                targetForRecord = { recordClientId ->
                    val parent = monitoringDao.getRecord(recordClientId, userId ?: UNOWNED_USER_ID)
                    val serverId = parent?.serverId
                    if (isEvidenceEligibleForRecord(parent) && !serverId.isNullOrBlank()) {
                        EvidenceUploadTarget(serverId)
                    } else {
                        null
                    }
                },
                localFileProblem = ::localEvidenceProblem,
                markUploading = { evidenceDao.markUploading(it, userId ?: UNOWNED_USER_ID) },
                markUploaded = { clientId, serverId -> evidenceDao.markUploaded(clientId, serverId, userId ?: UNOWNED_USER_ID) },
                markFailed = { clientId, message, retryable -> evidenceDao.markFailed(clientId, message, retryable, userId ?: UNOWNED_USER_ID) },
                copy = copy,
                upload = { item, target -> performEvidenceUpload(item, target.serverRecordId) },
            )
            runner.runOnce(limit)
        }

    private suspend fun performEvidenceUpload(item: EvidenceEntity, serverRecordId: String): EvidenceAttemptResult {
        val file = localFileFor(item) ?: return EvidenceAttemptResult.Failure(
            context.appCopy.getString(R.string.sync_err_evidence_missing), false,
        )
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
                message = context.appCopy.getString(R.string.sync_err_evidence_http, error.code(), detail),
                retryable = isEvidenceHttpRetryable(error.code()),
            )
        } catch (io: IOException) {
            EvidenceAttemptResult.Failure(
                context.appCopy.getString(R.string.sync_err_evidence_offline), retryable = true,
            )
        } catch (unexpected: Exception) {
            EvidenceAttemptResult.Failure(
                message = unexpected.syncReason(context.appCopy, R.string.sync_err_evidence_unexpected),
                retryable = false,
            )
        }
    }

    private fun localEvidenceProblem(item: EvidenceEntity): String? {
                val missing = context.appCopy.getString(R.string.sync_err_evidence_missing)
        val file = localFileFor(item) ?: return missing
        if (!file.isFile) return missing
        if (item.sizeBytes <= 0L || file.length() != item.sizeBytes) {
            return context.appCopy.getString(R.string.sync_err_evidence_size)
        }
        val digest = sha256Of(file)
        if (!digest.equals(item.sha256, ignoreCase = true)) {
            return context.appCopy.getString(R.string.sync_err_evidence_hash)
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
        val userId = owner() ?: return@withContext
        monitoringDao.enableRetry(listOf(clientId), System.currentTimeMillis(), userId)
        evidenceDao.retryFailedForRecord(clientId, userId)
        scheduler.schedule()
    }

    /**
     * Copies an unsynced failed/conflicted record and its media bytes into a fresh
     * local draft with a new clientId and new evidence clientIds. The original is
     * kept until the user explicitly discards it.
     */
    suspend fun copyAsNewDraft(clientId: String): String = withContext(Dispatchers.IO) {
        val userId = owner() ?: throw CopyFailure(UiText(R.string.repo_err_sign_in_required))
        val original = monitoringDao.get(clientId, userId)
            ?: throw CopyFailure(UiText(R.string.repo_err_local_record_missing))
        if (!(canCopyAsNewDraft(original.record.syncState))) {
            throw CopyFailure(UiText(R.string.repo_err_resubmit_state))
        }
        val newRecordId = UUID.randomUUID().toString()
        val targetDir = File(context.filesDir, "evidence/$newRecordId").apply { mkdirs() }
        try {
            val seeds = original.evidence.map { old ->
                                val missingOriginal = context.appCopy.getString(R.string.repo_err_original_evidence_missing)
                val source = localFileFor(old) ?: throw IOException(missingOriginal)
                if (!source.isFile) throw IOException(missingOriginal)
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
                if (!(copied > 0L)) throw CopyFailure(UiText(R.string.repo_err_evidence_empty))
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
        val userId = owner() ?: return@withContext false
        val existing = monitoringDao.get(clientId, userId) ?: return@withContext false
        if (!(canDiscardLocalDraft(existing.record.syncState))) {
            throw CopyFailure(UiText(R.string.repo_err_discard_submitted))
        }
        runCatching { File(context.filesDir, "evidence/$clientId").deleteRecursively() }
        monitoringDao.delete(clientId, userId)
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
        plotIdByActivityId: Map<String, String> = emptyMap(),
    ): Boolean = withContext(Dispatchers.IO) {
        val currentUserId = owner() ?: return@withContext false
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
                existing = monitoringDao.allRecords(currentUserId),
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
                    val current = monitoringDao.getRecord(proposed.clientId, currentUserId) ?: continue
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

    private fun importEvidence(recordId: String, userId: String, selection: EvidenceSelection): EvidenceEntity {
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
        } ?: throw IOException(context.appCopy.getString(R.string.repo_err_evidence_open))
        if (!(size > 0)) throw CopyFailure(UiText(R.string.repo_err_evidence_empty))
        return EvidenceEntity(
            clientId = evidenceId,
            userId = userId,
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
        if (!input.attested) throw CopyFailure(UiText(R.string.repo_err_attestation_confirm))
        if (!(input.projectId.isNotBlank() && input.plotId.isNotBlank() && input.activityId.isNotBlank())) {
            throw CopyFailure(UiText(R.string.repo_err_record_ids_required))
        }
        if (!(input.species.isNotBlank() && input.methodologyVersion.isNotBlank())) {
            throw CopyFailure(UiText(R.string.repo_err_species_version_required))
        }
        // Bounds live in domain/CaptureRules.kt so the queue and the form cannot drift apart from
        // each other or from the server that will judge the record on sync.
        captureGeometryBoundsError(input.latitude, input.longitude, input.gpsAccuracyMeters)
            ?.let { throw CopyFailure(it) }
        // Out of range is a broken record; merely low quality is a decision. The sheet draws the flag
        // from the same function and the monitor has to say they still mean it. The confirmation itself
        // is not stored: the record keeps the underlying facts (locationMocked, gpsAccuracyMeters,
        // coordinateSource), which a reviewer can read without trusting this device's checkbox.
        if (captureCoordinateAckReasons(input.gpsAccuracyMeters, input.locationMocked).isNotEmpty() &&
            !input.coordinateAcknowledged
        ) {
            throw CopyFailure(UiText(R.string.repo_err_coordinate_ack))
        }
        if (!(input.plantedCount > 0 && input.aliveCount >= 0 && input.aliveCount <= input.plantedCount)) {
            throw CopyFailure(UiText(R.string.repo_err_alive_count_range))
        }
        if (!(input.averageHeightMeters.isFinite() && input.averageHeightMeters > 0)) throw CopyFailure(UiText(R.string.repo_err_height_positive))
        if (!(input.observations.length <= MAX_OBSERVATIONS_LENGTH)) {
            throw CopyFailure(UiText(R.string.repo_err_observations_length, listOf(MAX_OBSERVATIONS_LENGTH)))
        }
        if (!(input.coordinateSource.trim().lowercase() in VALID_COORDINATE_SOURCES)) {
            throw CopyFailure(UiText(R.string.repo_err_coordinate_source))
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

/**
 * Why a failed record shows the sentence it does: a guard's own copy when it carried one, the throwable's
 * message when a library supplied it, the caller's copy otherwise — in the language picked now, because the
 * result is written into the row.
 */
private fun Throwable.syncReason(
    resources: Resources,
    @androidx.annotation.StringRes fallback: Int,
): String = (this as? CopyFailure)?.text?.render(resources)
    ?: safeSyncErrorText(message)
    ?: resources.getString(fallback)

private val Context.appCopy: Resources
    get() = LocalePreferences.wrapContext(this).resources
