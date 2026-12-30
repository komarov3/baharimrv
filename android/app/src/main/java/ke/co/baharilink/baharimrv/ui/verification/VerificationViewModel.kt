package ke.co.baharilink.baharimrv.ui.verification

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.local.SessionMetadataStore
import ke.co.baharilink.baharimrv.data.remote.ActivityDetailDto
import ke.co.baharilink.baharimrv.data.remote.ActivityEvidenceDto
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.data.remote.DecisionRequest
import ke.co.baharilink.baharimrv.data.remote.DocumentDto
import ke.co.baharilink.baharimrv.data.remote.MonitoringRecordViewDto
import ke.co.baharilink.baharimrv.data.remote.ProofDto
import ke.co.baharilink.baharimrv.data.remote.ProvenanceDto
import ke.co.baharilink.baharimrv.data.remote.QueueItemDto
import ke.co.baharilink.baharimrv.data.remote.StepUpRequest
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.domain.HashVerification
import ke.co.baharilink.baharimrv.domain.SharedDownload
import ke.co.baharilink.baharimrv.domain.apiErrorDetails
import ke.co.baharilink.baharimrv.domain.documentMimeType
import ke.co.baharilink.baharimrv.domain.documentSuggestedFileName
import ke.co.baharilink.baharimrv.domain.formatApiErrorMessage
import ke.co.baharilink.baharimrv.domain.mergeDocuments
import ke.co.baharilink.baharimrv.domain.mimeTypeFromHeader
import ke.co.baharilink.baharimrv.domain.proofMimeType
import ke.co.baharilink.baharimrv.domain.proofSuggestedFileName
import ke.co.baharilink.baharimrv.domain.readResponseBytesLimited
import ke.co.baharilink.baharimrv.domain.saveSharedDownload
import ke.co.baharilink.baharimrv.domain.sha256Verification
import ke.co.baharilink.baharimrv.domain.verificationErrorMessage
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.chainNetworkLabel
import ke.co.baharilink.baharimrv.ui.components.readableMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ACTION_VERIFICATION_DECISION = "verification_decision"

data class VoiceDownloadResult(
    val file: File? = null,
    val hashStatus: HashVerification? = null,
    val error: String? = null,
)

data class VerificationUiState(
    val activityId: String = "",
    val lookupInput: String = "",
    val isVerifier: Boolean = false,
    val provenance: LoadState<ProvenanceDto>? = null,
    val queue: LoadState<List<QueueItemDto>>? = null,
    val proofs: LoadState<List<ProofDto>>? = null,
    val working: Boolean = false,
    val decision: String = "",
    val notes: String = "",
    val methodologyVersion: String = "",
    val password: String = "",
    val disputeReason: String = "",
    val message: String? = null,
    val error: String? = null,
    val detail: ActivityDetailDto? = null,
    val monitoringRecords: List<MonitoringRecordViewDto> = emptyList(),
    val documents: List<DocumentDto> = emptyList(),
    val detailLoading: Boolean = false,
    val detailError: String? = null,
    val evidenceBytes: Map<String, ByteArray> = emptyMap(),
    val evidenceLoading: Set<String> = emptySet(),
    val mediaErrors: Map<String, String> = emptyMap(),
    val evidenceHashStatus: Map<String, HashVerification> = emptyMap(),
    val highlightedRecordId: String? = null,
    val downloadedDocuments: Map<String, SharedDownload> = emptyMap(),
    val downloadsInProgress: Set<String> = emptySet(),
    val documentFeedback: Map<String, String> = emptyMap(),
    val pendingDocumentOpenIds: Set<String> = emptySet(),
    val downloadedProofs: Map<String, SharedDownload> = emptyMap(),
    val proofFeedback: Map<String, String> = emptyMap(),
    val pendingProofOpenKeys: Set<String> = emptySet(),
    val proofPublicUrls: Map<String, String> = emptyMap(),
    val decisionIdempotencyKey: String = UUID.randomUUID().toString(),
    val decisionStepUpError: Boolean = false,
) {
    val requestId: String? get() = (provenance as? LoadState.Success)?.data?.activity?.verificationRequestId
    val achievementId: String? get() = (provenance as? LoadState.Success)?.data?.activity?.achievementId
}

/**
 * One destination, two modes: with no activity selected a verifier sees the real
 * queue, and any activity opens the provenance timeline plus field evidence the server publishes.
 */
@HiltViewModel
class VerificationViewModel @Inject constructor(
    private val repository: ProjectRepository,
    private val api: BahariMrvApi,
    private val sessionStore: SessionMetadataStore,
    @ApplicationContext private val appContext: Context,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val initialActivityId = savedStateHandle.get<String>("activityId").orEmpty()
    private val _state = MutableStateFlow(
        VerificationUiState(activityId = initialActivityId, lookupInput = initialActivityId),
    )
    val state = _state.asStateFlow()

    private var detailJob: Job? = null
    private val publicUrlRequested = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            val session = sessionStore.session.firstOrNull()
            _state.update { it.copy(isVerifier = session?.isVerifier == true) }
        }
        if (_state.value.activityId.isNotBlank()) load() else loadQueue()
    }

    fun update(transform: (VerificationUiState) -> VerificationUiState) = _state.update(transform)

    fun updateActivityId(value: String) = _state.update { it.copy(lookupInput = value) }

    fun updateLookupInput(value: String) = _state.update { it.copy(lookupInput = value) }

    fun submitLookup() {
        val id = _state.value.lookupInput.trim()
        if (id.isBlank()) {
            _state.update { it.copy(error = "Enter an activity ID to load its real verification history.") }
            return
        }
        openActivity(id)
    }

    private fun VerificationUiState.emptyDetailState(): VerificationUiState = copy(
            detail = null,
            monitoringRecords = emptyList(),
            documents = emptyList(),
            detailLoading = false,
            detailError = null,
            evidenceBytes = emptyMap(),
            evidenceLoading = emptySet(),
            mediaErrors = emptyMap(),
            evidenceHashStatus = emptyMap(),
            highlightedRecordId = null,
            downloadedDocuments = emptyMap(),
            downloadsInProgress = emptySet(),
            documentFeedback = emptyMap(),
            pendingDocumentOpenIds = emptySet(),
            downloadedProofs = emptyMap(),
            proofFeedback = emptyMap(),
            pendingProofOpenKeys = emptySet(),
            proofPublicUrls = emptyMap(),
        )

    fun openActivity(id: String) {
        detailJob?.cancel()
        _state.update {
            it.copy(
                activityId = id.trim(),
                lookupInput = id.trim(),
                provenance = null,
                proofs = null,
                message = null,
                error = null,
            ).emptyDetailState()
        }
        publicUrlRequested.clear()
        load()
    }

    fun showQueue() {
        detailJob?.cancel()
        _state.update {
            it.copy(activityId = "", provenance = null, proofs = null, message = null, error = null).emptyDetailState()
        }
        publicUrlRequested.clear()
        loadQueue()
    }

    fun loadQueue() {
        viewModelScope.launch {
            _state.update { it.copy(queue = LoadState.Loading) }
            try {
                _state.update { it.copy(queue = LoadState.Success(repository.verificationQueue().items)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(queue = LoadState.Error(error.verificationErrorMessage())) }
            }
        }
    }

    fun load() {
        val id = _state.value.activityId.trim()
        if (id.isBlank()) {
            _state.update { it.copy(provenance = LoadState.Error("Enter an activity ID to load its real verification history.")) }
            return
        }
        loadEvidenceDetail()
        viewModelScope.launch {
            _state.update { it.copy(provenance = LoadState.Loading, proofs = null, message = null, error = null) }
            try {
                val provenance = repository.provenance(id)
                if (_state.value.activityId.trim() != id) return@launch
                val provenanceDocs = provenance.documents
                _state.update {
                    it.copy(
                        provenance = LoadState.Success(provenance),
                        documents = mergeDocuments(it.documents, provenanceDocs),
                    )
                }
                loadProofs(provenance.activity.achievementId ?: id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (_state.value.activityId.trim() == id) {
                    _state.update { it.copy(provenance = LoadState.Error(error.verificationErrorMessage())) }
                }
            }
        }
    }

    /** Loads activity detail, all monitoring records (with fallback), and real project documents. */
    fun loadEvidenceDetail() {
        val id = _state.value.activityId.trim()
        if (id.isBlank()) return
        detailJob?.cancel()
        detailJob = viewModelScope.launch {
            _state.update { it.copy(detailLoading = true, detailError = null) }
            val errors = mutableListOf<String>()
            val detail: ActivityDetailDto? = try {
                api.activityDetail(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                errors += "Activity detail failed to load: ${error.verificationErrorMessage()}"
                null
            }

            if (detail == null) {
                if (_state.value.activityId.trim() == id) {
                    _state.update { it.copy(detailLoading = false, detailError = errors.joinToString("\n")) }
                }
                return@launch
            }

            var records: List<MonitoringRecordViewDto> = emptyList()
            try {
                val fetched = api.activityMonitoringRecords(id)
                records = if (fetched.isNotEmpty()) fetched else listOfNotNull(detail.record)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                records = listOfNotNull(detail.record)
                val fallbackNote = if (records.isEmpty()) {
                    "No summary record is available either."
                } else {
                    "Showing the activity summary record only."
                }
                errors += "Full monitoring record list unavailable: ${error.verificationErrorMessage()} $fallbackNote"
            }

            var projectDocuments: List<DocumentDto> = emptyList()
            try {
                projectDocuments = api.documents(detail.projectId).documents
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                errors += "Project documents failed to load: ${error.verificationErrorMessage()}"
            }

            if (_state.value.activityId.trim() != id) return@launch
            _state.update { current ->
                current.copy(
                    detail = detail,
                    monitoringRecords = records,
                    documents = mergeDocuments(projectDocuments, current.documents),
                    detailLoading = false,
                    detailError = errors.joinToString("\n").ifBlank { null },
                    methodologyVersion = current.methodologyVersion.ifBlank { detail.methodologyVersion.orEmpty() },
                )
            }
        }
    }

    private fun loadProofs(achievementId: String) {
        viewModelScope.launch {
            _state.update { it.copy(proofs = LoadState.Loading) }
            try {
                _state.update { it.copy(proofs = LoadState.Success(repository.proofs(achievementId).proofs)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(proofs = LoadState.Error(error.verificationErrorMessage())) }
            }
        }
    }

    fun loadEvidenceMedia(evidenceId: String, expectedSha256: String?, activityIdForScope: String? = null) {
        if (evidenceId.isBlank()) return
        if (evidenceId in _state.value.evidenceLoading) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    evidenceLoading = it.evidenceLoading + evidenceId,
                    mediaErrors = it.mediaErrors - evidenceId,
                )
            }
            try {
                val bytes = fetchEvidenceBytes(evidenceId, activityIdForScope)
                val hashStatus = sha256Verification(bytes, expectedSha256)
                _state.update {
                    it.copy(
                        evidenceBytes = it.evidenceBytes + (evidenceId to bytes),
                        evidenceHashStatus = it.evidenceHashStatus + (evidenceId to hashStatus),
                        evidenceLoading = it.evidenceLoading - evidenceId,
                        mediaErrors = it.mediaErrors - evidenceId,
                    )
                }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(evidenceLoading = it.evidenceLoading - evidenceId) }
                throw cancelled
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        evidenceLoading = it.evidenceLoading - evidenceId,
                        mediaErrors = it.mediaErrors + (evidenceId to error.verificationErrorMessage()),
                    )
                }
            }
        }
    }

    suspend fun prepareVoiceEvidence(
        evidenceId: String,
        expectedSha256: String?,
        activityIdForScope: String? = null,
    ): VoiceDownloadResult = withContext(Dispatchers.IO) {
        try {
            val cached = _state.value.evidenceBytes[evidenceId]
            val bytes = cached ?: fetchEvidenceBytes(evidenceId, activityIdForScope)
            val hashStatus = sha256Verification(bytes, expectedSha256)
            _state.update {
                it.copy(
                    evidenceBytes = it.evidenceBytes + (evidenceId to bytes),
                    evidenceHashStatus = it.evidenceHashStatus + (evidenceId to hashStatus),
                    mediaErrors = it.mediaErrors - evidenceId,
                )
            }
            val safeId = evidenceId.map { c -> if (c.isLetterOrDigit() || c == '-' || c == '_') c else '_' }.joinToString("")
            val folder = File(appContext.cacheDir, "media").apply { mkdirs() }
            val file = File(folder, "voice-$safeId.m4a")
            file.writeBytes(bytes)
            VoiceDownloadResult(file = file, hashStatus = hashStatus)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val message = error.verificationErrorMessage()
            _state.update { it.copy(mediaErrors = it.mediaErrors + (evidenceId to message)) }
            VoiceDownloadResult(error = message)
        }
    }

    private suspend fun fetchEvidenceBytes(evidenceId: String, activityIdForScope: String?): ByteArray =
        withContext(Dispatchers.IO) {
            val body = if (activityIdForScope.isNullOrBlank()) {
                api.evidenceMedia(evidenceId)
            } else {
                api.activityEvidenceMedia(activityIdForScope, evidenceId)
            }
            readResponseBytesLimited(body)
        }

    fun downloadDocument(document: DocumentDto, openAfter: Boolean = false) {
        val docId = document.id
        if (docId in _state.value.downloadsInProgress) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    downloadsInProgress = it.downloadsInProgress + docId,
                    documentFeedback = it.documentFeedback - docId,
                    pendingDocumentOpenIds = if (openAfter) it.pendingDocumentOpenIds + docId else it.pendingDocumentOpenIds - docId,
                )
            }
            try {
                val body = api.downloadDocument(docId)
                val headerMime = mimeTypeFromHeader(body.contentType()?.toString())
                val mime = documentMimeType(document.name, headerMime)
                val fileName = documentSuggestedFileName(document.name, mime)
                val shared = appContext.saveSharedDownload("documents", fileName, mime, body)
                _state.update {
                    it.copy(
                        downloadsInProgress = it.downloadsInProgress - docId,
                        downloadedDocuments = it.downloadedDocuments + (docId to shared),
                        documentFeedback = it.documentFeedback + (docId to shared.description),
                    )
                }
            } catch (cancelled: CancellationException) {
                _state.update {
                    it.copy(
                        downloadsInProgress = it.downloadsInProgress - docId,
                        pendingDocumentOpenIds = it.pendingDocumentOpenIds - docId,
                    )
                }
                throw cancelled
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        downloadsInProgress = it.downloadsInProgress - docId,
                        pendingDocumentOpenIds = it.pendingDocumentOpenIds - docId,
                        documentFeedback = it.documentFeedback + (docId to error.verificationErrorMessage()),
                    )
                }
            }
        }
    }

    /** Downloads an activity-level file (non-photo or photo export) through its activity media route. */
    fun downloadActivityEvidence(item: ActivityEvidenceDto, openAfter: Boolean = false) {
        val key = activityEvidenceDownloadKey(item.id)
        if (key in _state.value.downloadsInProgress) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    downloadsInProgress = it.downloadsInProgress + key,
                    documentFeedback = it.documentFeedback - key,
                    pendingDocumentOpenIds = if (openAfter) it.pendingDocumentOpenIds + key else it.pendingDocumentOpenIds - key,
                )
            }
            try {
                val body = api.activityEvidenceMedia(item.activityId, item.id)
                val headerMime = mimeTypeFromHeader(body.contentType()?.toString())
                val mime = headerMime ?: item.mediaType
                val ext = when {
                    item.mediaType.contains("jpeg") -> "jpg"
                    item.mediaType.contains("png") -> "png"
                    item.mediaType.contains("mp4") -> "m4a"
                    item.mediaType.contains("json") -> "json"
                    item.mediaType.contains("pdf") -> "pdf"
                    else -> "bin"
                }
                val fileName = documentSuggestedFileName("${item.kind}-${item.id}.$ext", mime)
                val shared = appContext.saveSharedDownload("evidence", fileName, mime, body)
                _state.update {
                    it.copy(
                        downloadsInProgress = it.downloadsInProgress - key,
                        downloadedDocuments = it.downloadedDocuments + (key to shared),
                        documentFeedback = it.documentFeedback + (key to shared.description),
                    )
                }
            } catch (cancelled: CancellationException) {
                _state.update {
                    it.copy(
                        downloadsInProgress = it.downloadsInProgress - key,
                        pendingDocumentOpenIds = it.pendingDocumentOpenIds - key,
                    )
                }
                throw cancelled
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        downloadsInProgress = it.downloadsInProgress - key,
                        pendingDocumentOpenIds = it.pendingDocumentOpenIds - key,
                        documentFeedback = it.documentFeedback + (key to error.verificationErrorMessage()),
                    )
                }
            }
        }
    }

    fun onDocumentOpenHandled(documentId: String, opened: Boolean, savedToDownloads: Boolean) {
        _state.update {
            it.copy(
                pendingDocumentOpenIds = it.pendingDocumentOpenIds - documentId,
                documentFeedback = if (opened) {
                    it.documentFeedback - documentId
                } else {
                    it.documentFeedback + (documentId to noViewerMessage(savedToDownloads))
                },
            )
        }
    }

    fun setDocumentFeedback(documentId: String, text: String) {
        _state.update { it.copy(documentFeedback = it.documentFeedback + (documentId to text)) }
    }

    fun downloadProof(proof: ProofDto, format: String, openAfter: Boolean = false) {
        val normalizedFormat = format.trim().lowercase().ifBlank { "pdf" }
        val key = proofDownloadKey(proof.id, normalizedFormat)
        if (key in _state.value.downloadsInProgress) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    downloadsInProgress = it.downloadsInProgress + key,
                    proofFeedback = it.proofFeedback - key,
                    pendingProofOpenKeys = if (openAfter) it.pendingProofOpenKeys + key else it.pendingProofOpenKeys - key,
                )
            }
            try {
                val body = api.downloadProof(proof.id, normalizedFormat)
                val headerMime = mimeTypeFromHeader(body.contentType()?.toString())
                val mime = proofMimeType(normalizedFormat, headerMime)
                val fileName = proofSuggestedFileName(proof.id, proof.version, normalizedFormat)
                val shared = appContext.saveSharedDownload("proofs", fileName, mime, body)
                _state.update {
                    it.copy(
                        downloadsInProgress = it.downloadsInProgress - key,
                        downloadedProofs = it.downloadedProofs + (key to shared),
                        proofFeedback = it.proofFeedback + (key to shared.description),
                    )
                }
            } catch (cancelled: CancellationException) {
                _state.update {
                    it.copy(
                        downloadsInProgress = it.downloadsInProgress - key,
                        pendingProofOpenKeys = it.pendingProofOpenKeys - key,
                    )
                }
                throw cancelled
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        downloadsInProgress = it.downloadsInProgress - key,
                        pendingProofOpenKeys = it.pendingProofOpenKeys - key,
                        proofFeedback = it.proofFeedback + (key to error.verificationErrorMessage()),
                    )
                }
            }
        }
    }

    fun onProofOpenHandled(key: String, opened: Boolean, savedToDownloads: Boolean) {
        _state.update {
            it.copy(
                pendingProofOpenKeys = it.pendingProofOpenKeys - key,
                proofFeedback = if (opened) {
                    it.proofFeedback - key
                } else {
                    it.proofFeedback + (key to noViewerMessage(savedToDownloads))
                },
            )
        }
    }

    fun setProofFeedback(key: String, text: String) {
        _state.update { it.copy(proofFeedback = it.proofFeedback + (key to text)) }
    }

    private fun noViewerMessage(savedToDownloads: Boolean): String =
        if (savedToDownloads) "Saved to Downloads — no installed viewer opened it"
        else "Saved to app storage — no installed viewer opened it"

    fun loadProofPublicUrl(proofId: String) {
        if (proofId.isBlank() || proofId in publicUrlRequested) return
        publicUrlRequested.add(proofId)
        viewModelScope.launch {
            try {
                val url = api.publicProof(proofId).url?.trim().orEmpty()
                if (url.isNotBlank()) {
                    _state.update { it.copy(proofPublicUrls = it.proofPublicUrls + (proofId to url)) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Fallback API URL is deterministic and still resolves the proof ID.
            }
        }
    }

    fun focusRecord(recordId: String?) {
        _state.update { it.copy(highlightedRecordId = recordId) }
    }

    /** Proofs are rebuilt from server state; nothing here renders a claim the backend did not return. */
    fun generateProof() {
        val achievementId = _state.value.achievementId
        if (achievementId.isNullOrBlank()) {
            _state.update { it.copy(error = "No achievement has been recorded for this activity yet, so there is nothing to prove.") }
            return
        }
        submit({ "Proof v${it.version} (${it.status}) generated." }, { repository.generateProof(achievementId) }) {
            loadProofs(achievementId)
        }
    }

    fun markAchieved() {
        val id = _state.value.activityId.trim()
        submit({ "Recorded: ${it.activity.status}. Provenance anchoring is tracked as a separate event." }, { repository.completeActivity(id) }) { load() }
    }

    fun retryAnchor() {
        val id = _state.value.activityId.trim()
        submit({ "Anchor retry returned ${it.status} on ${chainNetworkLabel(it.event?.network)}." }, { repository.retryAnchor(id) }) { load() }
    }

    fun dispute() {
        val id = _state.value.activityId.trim()
        val reason = _state.value.disputeReason
        submit({ "Dispute ${it.id} recorded as ${it.status}." }, { repository.dispute(id, reason) }) {
            _state.update { it.copy(disputeReason = "") }
            load()
        }
    }

    fun selectDecision(value: String) {
        _state.update {
            it.copy(
                decision = value,
                decisionIdempotencyKey = if (value != it.decision) UUID.randomUUID().toString() else it.decisionIdempotencyKey,
            )
        }
    }

    /**
     * Keeps the password step-up flow and a stable idempotency key across retries of the
     * same attempt so a retried tap cannot record two decisions.
     */
    fun submitDecision() {
        val current = _state.value
        if (current.working) return
        val requestId = current.requestId
        if (requestId == null) {
            _state.update { it.copy(error = "This activity has no verification request assigned yet.") }
            return
        }
        if (current.decision.isBlank()) {
            _state.update { it.copy(error = "Choose approve, reject or request corrections before recording a decision.") }
            return
        }
        if (current.notes.isBlank()) {
            _state.update { it.copy(error = "A written rationale is required with every decision.") }
            return
        }
        if (current.methodologyVersion.isBlank()) {
            _state.update { it.copy(error = "The methodology version is required before recording a decision.") }
            return
        }
        if (current.password.isBlank()) {
            _state.update { it.copy(error = "Confirm your password to authorise this action.") }
            return
        }
        val attemptKey = current.decisionIdempotencyKey.ifBlank { UUID.randomUUID().toString() }
        viewModelScope.launch {
            _state.update {
                it.copy(
                    working = true,
                    error = null,
                    message = null,
                    decisionStepUpError = false,
                    decisionIdempotencyKey = attemptKey,
                )
            }
            try {
                val ticket = api.stepUp(StepUpRequest(password = current.password, action = ACTION_VERIFICATION_DECISION))
                check(ticket.stepUpCode.isNotBlank()) { "The server did not issue a confirmation ticket" }
                check(ticket.action == ACTION_VERIFICATION_DECISION) { "The confirmation ticket is not valid for this action" }
                val recorded = api.decision(
                    requestId,
                    DecisionRequest(
                        decision = current.decision,
                        notes = current.notes.trim(),
                        methodologyVersion = current.methodologyVersion.trim(),
                        stepUpCode = ticket.stepUpCode,
                        idempotencyKey = attemptKey,
                    ),
                )
                _state.update {
                    it.copy(
                        working = false,
                        password = "",
                        notes = "",
                        decision = "",
                        decisionStepUpError = false,
                        decisionIdempotencyKey = UUID.randomUUID().toString(),
                        message = "Decision recorded as ${recorded.status}.",
                    )
                }
                load()
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(working = false) }
                throw cancelled
            } catch (error: Exception) {
                val details = error.apiErrorDetails()
                _state.update {
                    it.copy(
                        working = false,
                        error = formatApiErrorMessage(details),
                        decisionStepUpError = details.isStepUpError,
                    )
                }
            }
        }
    }

    private fun <T> submit(report: (T) -> String, call: suspend () -> T, then: (() -> Unit)? = null) {
        viewModelScope.launch {
            _state.update { it.copy(working = true, error = null, message = null) }
            try {
                _state.update { it.copy(working = false, message = report(call())) }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(working = false) }
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(working = false, error = error.readableMessage()) }
            }
            then?.invoke()
        }
    }
}

fun proofDownloadKey(proofId: String, format: String): String = "$proofId:${format.trim().lowercase()}"

fun activityEvidenceDownloadKey(evidenceId: String): String = "activity-evidence:$evidenceId"
