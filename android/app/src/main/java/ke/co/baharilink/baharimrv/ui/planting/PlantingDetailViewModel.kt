package ke.co.baharilink.baharimrv.ui.planting

import android.graphics.Bitmap
import ke.co.baharilink.baharimrv.ui.components.readableMessageText
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.local.EvidenceUploadState
import ke.co.baharilink.baharimrv.data.remote.ActivityDetailDto
import ke.co.baharilink.baharimrv.data.repository.MonitoringRepository
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.domain.ActivityEvidenceGroups
import ke.co.baharilink.baharimrv.domain.AnchorReadout
import ke.co.baharilink.baharimrv.domain.AnchorSurface
import ke.co.baharilink.baharimrv.domain.QueuedEvidenceRow
import ke.co.baharilink.baharimrv.domain.anchorEventId
import ke.co.baharilink.baharimrv.domain.groupActivityEvidence
import ke.co.baharilink.baharimrv.domain.toReadout
import ke.co.baharilink.baharimrv.domain.validateVerifierAssignment
import ke.co.baharilink.baharimrv.domain.verificationRequestStateNoteRes
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.CopyFailure
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PlantingPhotoRef(
    val evidenceId: String,
    // null identifies monitoring evidence; manager uploads use the activity proxy.
    val activityId: String? = null,
)

data class PlantingDetailUiState(
    // null = not yet requested; Loading = in flight; Success/Error = done
    val detail: LoadState<ActivityDetailDto>? = null,
    // Keep the source with the image so a new selection cannot show the old photo.
    val imageRef: PlantingPhotoRef? = null,
    val image: LoadState<ImageBitmap>? = null,
    val renaming: Boolean = false,
    val renameError: UiText? = null,

    /** The ledger's own answer about this activity, never a locally inferred one. */
    val anchor: AnchorSurface? = null,
    val anchorWorking: Boolean = false,
    val anchorNotice: UiText? = null,

    /** Server rows and this handset's rows, kept in the two groups they belong to. */
    val evidence: ActivityEvidenceGroups = ActivityEvidenceGroups(),
    val evidenceError: UiText? = null,
    val evidenceLoaded: Boolean = false,

    val verifierId: String = "",
    val assignErrors: Map<String, UiText> = emptyMap(),
    val assigning: Boolean = false,
    val assignMessage: UiText? = null,
    /** The status word the server gave back for the request this screen opened, if any. */
    val assignedStatus: String? = null,
)

@HiltViewModel
class PlantingDetailViewModel @Inject constructor(
    private val repository: ProjectRepository,
    // Default keeps manual construction (plain JUnit ViewModel tests) source-compatible; the queue it
    // reads is already scoped to the signed-in owner inside the repository.
    private val monitoring: MonitoringRepository? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(PlantingDetailUiState())
    val state = _state.asStateFlow()
    private var imageJob: Job? = null

    /** The event the current anchor surface was read from, so a retry refreshes the same row. */
    private var anchorRow: String? = null

    fun rename(activityId: String, title: String, onSuccess: () -> Unit) {
        if (_state.value.renaming) return
        _state.update { it.copy(renaming = true, renameError = null) }
        viewModelScope.launch {
            try {
                val result = repository.updateActivityTitle(activityId, title)
                _state.update {
                    val current = (it.detail as? LoadState.Success)?.data
                    it.copy(renaming = false, detail = current?.let { dto -> LoadState.Success(dto.copy(title = result.title)) } ?: it.detail)
                }
                onSuccess()
            } catch (e: Exception) {
                _state.update { it.copy(renaming = false, renameError = e.readableMessageText()) }
            }
        }
    }

    fun load(activityId: String) {
        anchorRow = null
        _state.update {
            it.copy(
                detail = LoadState.Loading,
                anchor = AnchorSurface.Loading,
                anchorNotice = null,
                evidence = ActivityEvidenceGroups(),
                evidenceError = null,
                evidenceLoaded = false,
                assignErrors = emptyMap(),
                assignMessage = null,
            )
        }
        viewModelScope.launch {
            try {
                val detail = repository.activityDetail(activityId)
                _state.update { it.copy(detail = LoadState.Success(detail)) }
            } catch (e: Exception) {
                _state.update { it.copy(detail = LoadState.Error(e.readableMessageText())) }
            }
        }
        loadAnchor(activityId)
        loadEvidence(activityId)
    }

    /**
     * Asks the server what the ledger says, rather than reading this device's own bookkeeping.
     * `GET /api/v1/anchors/{id}/status` is keyed on a provenance event, so the timeline is fetched
     * first and the newest achievement claim is the one reported.
     */
    fun loadAnchor(activityId: String) {
        viewModelScope.launch {
            _state.update { it.copy(anchor = AnchorSurface.Loading) }
            try {
                val events = repository.provenance(activityId).events
                val eventId = anchorEventId(events)
                if (eventId == null) {
                    anchorRow = null
                    _state.update { it.copy(anchor = AnchorSurface.NoClaim) }
                    return@launch
                }
                anchorRow = eventId
                val readout = repository.anchorStatus(eventId).toReadout()
                _state.update { it.copy(anchor = AnchorSurface.Read(readout)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _state.update { it.copy(anchor = AnchorSurface.Unavailable(e.readableMessageText())) }
            }
        }
    }

    /**
     * Re-asks the ledger for the same event without disturbing the rest of the report, so a worker
     * waiting on an anchor can check it again instead of leaving and returning. With no event remembered
     * — a failed first read — the timeline is walked again, which is what [loadAnchor] does.
     */
    fun refreshAnchor(activityId: String) {
        val eventId = anchorRow ?: run { loadAnchor(activityId); return }
        viewModelScope.launch {
            _state.update { it.copy(anchorWorking = true) }
            try {
                val readout: AnchorReadout = repository.anchorStatus(eventId).toReadout()
                _state.update {
                    it.copy(anchorWorking = false, anchor = AnchorSurface.Read(readout), anchorNotice = UiText(R.string.plant_anchor_reloaded))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _state.update {
                    it.copy(anchorWorking = false, anchor = AnchorSurface.Unavailable(e.readableMessageText()))
                }
            }
        }
    }

    /**
     * Asks the server to publish the claim again. Nothing here claims the retry confirmed anything:
     * the surface is re-read afterwards, and the readback is what a worker sees.
     */
    fun retryAnchor(activityId: String) {
        if (_state.value.anchorWorking) return
        viewModelScope.launch {
            _state.update { it.copy(anchorWorking = true, anchorNotice = null) }
            try {
                val response = repository.retryAnchor(activityId)
                _state.update {
                    it.copy(
                        anchorNotice = UiText(
                            R.string.plant_anchor_retry_sent,
                            listOf(response.status, response.event?.network.orEmpty()),
                        ),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _state.update { it.copy(anchorWorking = false, anchor = AnchorSurface.Unavailable(e.readableMessageText())) }
                return@launch
            }
            _state.update { it.copy(anchorWorking = false) }
            loadAnchor(activityId)
        }
    }

    fun loadEvidence(activityId: String) {
        viewModelScope.launch {
            // Metadata only: the queue is read as rows, and no file is opened or copied here.
            val queued = queuedEvidence(activityId)
            val server = runCatching { repository.activityEvidence(activityId) }
                .getOrElse { error ->
                    if (error is CancellationException) throw error
                    _state.update {
                        it.copy(
                            evidence = groupActivityEvidence(emptyList(), queued),
                            evidenceError = error.readableMessageText(),
                            evidenceLoaded = true,
                        )
                    }
                    return@launch
                }
            _state.update {
                it.copy(
                    evidence = groupActivityEvidence(server, queued),
                    evidenceError = null,
                    evidenceLoaded = true,
                )
            }
        }
    }

    /**
     * This handset's not-yet-published captures for one activity, as metadata only. The read goes
     * through the repository's owner-scoped record flow, so a second monitor's queue on the same
     * shared phone is not part of the snapshot, and a row already reported as uploaded is skipped —
     * that file belongs to the server group, not this one.
     */
    private suspend fun queuedEvidence(activityId: String): List<QueuedEvidenceRow> {
        val source = monitoring ?: return emptyList()
        if (activityId.isBlank()) return emptyList()
        val rows = runCatching { source.records.first() }.getOrNull() ?: return emptyList()
        return rows.filter { it.record.activityId == activityId }
            .flatMap { row ->
                row.evidence
                    .filter { it.uploadState != EvidenceUploadState.UPLOADED }
                    .map {
                        QueuedEvidenceRow(
                            evidenceClientId = it.clientId,
                            recordClientId = it.recordClientId,
                            kind = it.kind.name.lowercase(),
                            mimeType = it.mimeType,
                            sha256 = it.sha256,
                            sizeBytes = it.sizeBytes,
                            capturedAtEpochMs = it.capturedAtEpochMs,
                            uploadState = it.uploadState.name,
                        )
                    }
            }
    }

    fun setVerifierId(value: String) {
        _state.update { it.copy(verifierId = value, assignErrors = it.assignErrors - "verifierId", assignMessage = null) }
    }

    /**
     * Hands the activity to an independent verifier. The role rule is the server's own — a project
     * manager or an administrator — and the surface shows this only when `canManage` said so, which is
     * the same check the backend ran for this very activity.
     */
    fun submitVerification(activityId: String) {
        if (_state.value.assigning) return
        val errors = validateVerifierAssignment(activityId, _state.value.verifierId)
        if (errors.isNotEmpty()) {
            _state.update { it.copy(assignErrors = errors, assignMessage = null) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(assigning = true, assignErrors = emptyMap(), assignMessage = null) }
            try {
                val request = repository.submitVerification(activityId, _state.value.verifierId.trim())
                _state.update {
                    it.copy(
                        assigning = false,
                        assignedStatus = request.status,
                        assignMessage = UiText(verificationRequestStateNoteRes(request.status)),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: CopyFailure) {
                _state.update { it.copy(assigning = false, assignErrors = mapOf("verifierId" to e.text)) }
            } catch (e: Exception) {
                _state.update { it.copy(assigning = false, assignMessage = e.readableMessageText()) }
            }
        }
    }

    /**
     * Streams one evidence object's bytes over the authenticated Retrofit client and
     * decodes them into an ImageBitmap for the thumbnail and the full-screen overlay.
     * Decoding runs on Dispatchers.IO and is downsampled so a large field photo never
     * decodes every pixel and risks an out-of-memory crash on a phone.
     */
    fun loadImage(evidenceId: String, activityId: String? = null) {
        imageJob?.cancel()
        _state.update { it.copy(imageRef = PlantingPhotoRef(evidenceId, activityId), image = LoadState.Loading) }
        imageJob = viewModelScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    val body = if (activityId == null) repository.evidenceMedia(evidenceId)
                        else repository.activityEvidenceMedia(activityId, evidenceId)
                    val bytes = body.use { it.bytes() }
                    coroutineContext.ensureActive()
                    decodeSampled(bytes)
                }
                coroutineContext.ensureActive()
                if (bitmap == null) {
                    _state.update { it.copy(image = LoadState.Error(UiText(R.string.plant_err_decode_image))) }
                } else {
                    _state.update { it.copy(image = LoadState.Success(bitmap.asImageBitmap())) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A cancelled blocking read may fail with an I/O exception instead.
                coroutineContext.ensureActive()
                _state.update { it.copy(image = LoadState.Error(e.readableMessageText())) }
            }
        }
    }

    fun clearImage() {
        imageJob?.cancel()
        imageJob = null
        _state.update { it.copy(imageRef = null, image = null) }
    }

    private fun decodeSampled(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, 2048) }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun sampleSize(width: Int, height: Int, target: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        while ((width / sample) > target || (height / sample) > target) sample *= 2
        return sample
    }
}
