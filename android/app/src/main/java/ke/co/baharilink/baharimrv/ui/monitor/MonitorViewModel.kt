package ke.co.baharilink.baharimrv.ui.monitor

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.MonitoringWithEvidence
import ke.co.baharilink.baharimrv.data.local.ProjectSelectionStore
import ke.co.baharilink.baharimrv.data.local.SessionMetadataStore
import ke.co.baharilink.baharimrv.data.local.capabilities
import ke.co.baharilink.baharimrv.data.remote.MethodologyDto
import ke.co.baharilink.baharimrv.data.remote.PlotDto
import ke.co.baharilink.baharimrv.data.remote.ConditionsDto
import ke.co.baharilink.baharimrv.data.remote.ProjectActivityDto
import ke.co.baharilink.baharimrv.data.remote.ProjectRowDto
import ke.co.baharilink.baharimrv.data.repository.CaptureInput
import ke.co.baharilink.baharimrv.data.repository.EvidenceSelection
import ke.co.baharilink.baharimrv.data.repository.MonitoringRepository
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.domain.COORDINATE_SOURCE_GPS
import ke.co.baharilink.baharimrv.domain.COORDINATE_SOURCE_MANUAL
import ke.co.baharilink.baharimrv.domain.COORDINATE_SOURCE_NETWORK
import ke.co.baharilink.baharimrv.domain.COORDINATE_SOURCE_UNRECORDED
import ke.co.baharilink.baharimrv.domain.CacheClaim
import ke.co.baharilink.baharimrv.domain.CoordinateAckReason
import ke.co.baharilink.baharimrv.domain.LOW_ACCURACY_WARNING_METRES
import ke.co.baharilink.baharimrv.domain.captureCoordinateAckReasons
import ke.co.baharilink.baharimrv.domain.validateCaptureGeometry
import ke.co.baharilink.baharimrv.location.DeviceLocationRepository
import ke.co.baharilink.baharimrv.location.cleanupOldCaptureTempFiles
import ke.co.baharilink.baharimrv.location.deleteTemporaryCameraFile
import ke.co.baharilink.baharimrv.location.isTemporaryVoiceFile
import androidx.annotation.StringRes
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.readableMessageText
import ke.co.baharilink.baharimrv.ui.components.CopyFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull

import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Tells a device GPS fix, network fix and typed coordinates apart. */
enum class CoordinateSource { NONE, DEVICE_FIX, NETWORK, MANUAL }

fun CoordinateSource.toStorageValue(): String = when (this) {
    CoordinateSource.DEVICE_FIX -> COORDINATE_SOURCE_GPS
    CoordinateSource.NETWORK -> COORDINATE_SOURCE_NETWORK
    CoordinateSource.MANUAL -> COORDINATE_SOURCE_MANUAL
    CoordinateSource.NONE -> COORDINATE_SOURCE_UNRECORDED
}

fun coordinateSourceFromProviderSource(source: String): CoordinateSource =
    if (source == COORDINATE_SOURCE_NETWORK) CoordinateSource.NETWORK else CoordinateSource.DEVICE_FIX


fun formatEnvironmentObservationSnippet(conditions: ConditionsDto): String {
    val parts = mutableListOf<String>()
    conditions.tideSummary?.takeIf { it.isNotBlank() }?.let { parts.add("Tide: $it") }
    conditions.weatherSummary?.takeIf { it.isNotBlank() }?.let { parts.add("Weather: $it") }
    if (parts.isEmpty()) return ""
    val sourceTag = conditions.fetchedAt?.takeIf { it.isNotBlank() }
        ?.let { " (Open-Meteo, $it)" } ?: " (Open-Meteo)"
    return parts.joinToString("; ") + sourceTag
}

fun appendEnvironmentToObservations(existing: String, snippet: String, maxLength: Int): String {
    val clean = snippet.trim()
    if (clean.isEmpty() || maxLength <= 0) return existing
    if (existing.contains(clean)) return existing
    val combined = if (existing.isBlank()) clean else existing.trimEnd() + "\n" + clean
    return if (combined.length <= maxLength) combined else combined.take(maxLength)
}

data class MonitorUiState(
    val projectId: String = "",
    val plotId: String = "",
    val activityId: String = "",
    val methodologyVersion: String = "",
    val latitude: String = "",
    val longitude: String = "",
    val gpsAccuracy: String = "",
    val coordinateSource: CoordinateSource = CoordinateSource.NONE,
    // Only ever set from LocationFix.isMock, so it describes a device-reported fix. Manual edits
    // clear it: hand-typed coordinates are a different problem and get flagged as one.
    val coordinateMocked: Boolean = false,
    // Set only by the confirmation dialog, and cleared by every coordinate edit: a monitor who confirmed
    // one fix has not confirmed the next one.
    val coordinateAcknowledged: Boolean = false,
    val coordinateAckPrompt: Boolean = false,
    val plantedCount: String = "",
    val aliveCount: String = "",
    val averageHeight: String = "",
    val species: String = "",
    val observations: String = "",
    val environmentLoading: Boolean = false,
    val environmentError: UiText? = null,
    val environmentInserted: Boolean = false,
    val attested: Boolean = false,
    val evidence: List<EvidenceSelection> = emptyList(),
    val records: List<MonitoringWithEvidence> = emptyList(),
    val pendingCount: Int = 0,
    val pendingEvidenceCount: Int = 0,
    val failedEvidenceCount: Int = 0,
    val conflictCount: Int = 0,
    val failedCount: Int = 0,
    val offlineNotice: List<UiText>? = null,
    val recoveredCaptures: CacheClaim? = null,
    val locating: Boolean = false,
    val saving: Boolean = false,
    val recording: Boolean = false,
    val message: UiText? = null,
    val error: UiText? = null,
    // dropdowns
    val availableProjects: List<ProjectRowDto> = emptyList(),
    val availablePlots: List<PlotDto> = emptyList(),
    val availableActivities: List<ProjectActivityDto> = emptyList(),
    val availableMethodologies: List<MethodologyDto> = emptyList(),
    val projectsLoading: Boolean = false,
    val plotsLoading: Boolean = false,
    val activitiesLoading: Boolean = false,
    val methodologiesLoading: Boolean = false,
    val canCapture: Boolean = false,
)

private fun <T> required(value: T?, @StringRes messageId: Int): T = value ?: throw CopyFailure(UiText(messageId))

@HiltViewModel
class MonitorViewModel @Inject constructor(
    private val repository: MonitoringRepository,
    private val projectRepository: ProjectRepository,
    private val locationRepository: DeviceLocationRepository,
    private val selection: ProjectSelectionStore,
    private val sessionMetadata: SessionMetadataStore,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(MonitorUiState())
    val state = _state.asStateFlow()

    private val referenceIssues = LinkedHashMap<String, UiText>()
    private var lastLoadedProjectId: String? = null

    init {
        // monitoring.go accepts a record from manager, admin, or the monitor assigned to the plot.
        viewModelScope.launch {
            sessionMetadata.session.collect { session ->
                _state.update { it.copy(canCapture = session.capabilities.canCapture) }
            }
        }
        // A sign-in can hand this account captures it never recorded, so the recovery is said out
        // loud above the queue rather than toasted once: the records are still there when the person
        // looks back, and so is the reason.
        viewModelScope.launch {
            repository.recoveredCaptures.collect { claim -> _state.update { it.copy(recoveredCaptures = claim) } }
        }
        viewModelScope.launch { repository.records.collect { records -> _state.update { it.copy(records = records) } } }
        viewModelScope.launch {
            combine(
                repository.pendingCount,
                repository.conflictCount,
                repository.failedCount,
                repository.pendingEvidenceCount,
                repository.failedEvidenceCount,
            ) { pending, conflicts, failed, pendingEv, failedEv ->
                arrayOf(pending, conflicts, failed, pendingEv, failedEv)
            }.collect { counts ->
                _state.update {
                    it.copy(
                        pendingCount = counts[0],
                        conflictCount = counts[1],
                        failedCount = counts[2],
                        pendingEvidenceCount = counts[3],
                        failedEvidenceCount = counts[4],
                    )
                }
            }
        }
        viewModelScope.launch { cleanupStaleTempFiles() }
        viewModelScope.launch {
            selection.selectedProjectId.collect { id ->
                if (_state.value.projectId.isBlank() && id.isNotBlank()) {
                    _state.update { it.copy(projectId = id) }
                    loadPlotsAndActivities(id)
                }
            }
        }
        loadProjects()
        loadMethodologies()
    }

    private fun cleanupStaleTempFiles() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { cleanupOldCaptureTempFiles(context.cacheDir) }
        }
    }

    /**
     * Issues are named [UiText]s so the surface resolves them in composition: switching language
     * re-renders the banner instead of leaving English baked into the state. The repository's own
     * offline notices arrive as named copy for the same reason.
     */
    private fun noteReferenceIssue(source: String, message: UiText?) {
        if (message == null) referenceIssues.remove(source) else referenceIssues[source] = message
        val combined = referenceIssues.values.distinct().toList().takeIf { it.isNotEmpty() }
        _state.update { it.copy(offlineNotice = combined) }
    }

    fun refreshReferenceData() {
        referenceIssues.clear()
        _state.update { it.copy(offlineNotice = null) }
        loadProjects()
        loadMethodologies()
        val projectId = _state.value.projectId
        if (projectId.isNotBlank()) loadPlotsAndActivities(projectId, force = true)
    }

    fun acknowledgeRecoveredCaptures() = repository.acknowledgeRecoveredCaptures()

    private fun loadProjects() {
        _state.update { it.copy(projectsLoading = true) }
        viewModelScope.launch {
            try {
                val result = projectRepository.loadCachedProjectsList()
                _state.update { it.copy(availableProjects = result.value, projectsLoading = false) }
                if (!result.fromCache && result.value.isNotEmpty()) {
                    viewModelScope.launch {
                        projectRepository.preCacheProjectReferences(result.value.map { it.id })
                    }
                }
                noteReferenceIssue("projects", result.notice)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(projectsLoading = false) }
                noteReferenceIssue("projects", UiText(R.string.mon_notice_projects_refresh, listOf(error.readableMessageText())))
            }
        }
    }

    private fun loadMethodologies() {
        _state.update { it.copy(methodologiesLoading = true) }
        viewModelScope.launch {
            try {
                val result = projectRepository.loadCachedMethodologiesList()
                _state.update { it.copy(availableMethodologies = result.value, methodologiesLoading = false) }
                noteReferenceIssue("methodologies", result.notice)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(methodologiesLoading = false) }
                noteReferenceIssue("methodologies", UiText(R.string.mon_notice_methodologies_refresh, listOf(error.readableMessageText())))
            }
        }
    }

    fun selectProject(projectId: String) {
        _state.update {
            it.copy(projectId = projectId, plotId = "", activityId = "", availablePlots = emptyList(), availableActivities = emptyList())
        }
        if (projectId.isNotBlank()) loadPlotsAndActivities(projectId)
    }

    private fun loadPlotsAndActivities(projectId: String, force: Boolean = false) {
        if (!force && lastLoadedProjectId == projectId && _state.value.availablePlots.isNotEmpty()) return
        lastLoadedProjectId = projectId
        _state.update { it.copy(plotsLoading = true, activitiesLoading = true) }
        viewModelScope.launch {
            var plotsError: UiText? = null
            try {
                val plots = projectRepository.loadCachedPlots(projectId)
                _state.update { current ->
                    if (current.projectId == projectId) current.copy(availablePlots = plots.value, plotsLoading = false) else current.copy(plotsLoading = false)
                }
                noteReferenceIssue("plots", plots.notice)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                plotsError = error.readableMessageText()
                _state.update { it.copy(plotsLoading = false) }
                noteReferenceIssue("plots", UiText(R.string.mon_notice_plots_load, listOf(plotsError!!)))
            }

            var activities: List<ProjectActivityDto> = emptyList()
            try {
                val result = projectRepository.loadCachedActivitiesList(projectId)
                activities = result.value
                _state.update { current ->
                    if (current.projectId == projectId) current.copy(availableActivities = result.value, activitiesLoading = false) else current.copy(activitiesLoading = false)
                }
                noteReferenceIssue("activities", result.notice)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(activitiesLoading = false) }
                noteReferenceIssue("activities", UiText(R.string.mon_notice_activities_load, listOf(error.readableMessageText())))
            }

            // Merge server-submitted history for all of this project's activities; surface partial failure.
            val merged = runCatching {
                repository.mergeServerHistory(
                    activityIds = activities.map { it.id },
                    projectId = projectId,
                    plotIdByActivityId = activities.associate { it.id to it.plotId },
                )
            }.getOrElse { if (it is CancellationException) throw it else false }
            noteReferenceIssue("history", if (merged) null else UiText(R.string.mon_notice_history_refresh))
        }
    }

    fun update(transform: (MonitorUiState) -> MonitorUiState) = _state.update(transform)

    fun autofillEnvironmentIntoObservations() {
        val current = _state.value
        if (current.environmentLoading) return
        if (current.projectId.isBlank()) {
            _state.update { it.copy(environmentError = UiText(R.string.mon_env_need_location), environmentInserted = false) }
            return
        }
        val plotId = current.plotId.trim().ifBlank { null }
        val lat = current.latitude.trim().toDoubleOrNull()
        val lon = current.longitude.trim().toDoubleOrNull()
        val hasGps = lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0
        if (plotId == null && !hasGps) {
            _state.update { it.copy(environmentError = UiText(R.string.mon_env_need_location), environmentInserted = false) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(environmentLoading = true, environmentError = null, environmentInserted = false) }
            try {
                val cond = projectRepository.conditions(
                    current.projectId,
                    plotId = plotId,
                    lat = if (plotId == null) lat else null,
                    lon = if (plotId == null) lon else null,
                )
                val snippet = formatEnvironmentObservationSnippet(cond)
                if (snippet.isEmpty()) {
                    _state.update { it.copy(environmentLoading = false, environmentError = UiText(R.string.mon_env_unavailable)) }
                } else {
                    _state.update {
                        it.copy(
                            observations = appendEnvironmentToObservations(it.observations, snippet, MonitoringRepository.MAX_OBSERVATIONS_LENGTH),
                            environmentLoading = false,
                            environmentError = null,
                            environmentInserted = true,
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        environmentLoading = false,
                        environmentError = UiText(R.string.mon_env_unavailable),
                    )
                }
            }
        }
    }

    fun locate() {
        viewModelScope.launch {
            _state.update { it.copy(locating = true, error = null) }
            try {
                val fix = locationRepository.currentLocation()
                _state.update {
                    it.copy(
                        locating = false,
                        latitude = fix.latitude.toString(),
                        longitude = fix.longitude.toString(),
                        gpsAccuracy = fix.accuracyMeters.toString(),
                        coordinateSource = coordinateSourceFromProviderSource(fix.source),
                        // isMock was computed at capture time and read by nothing. It is the one
                        // coordinate problem a monitor can choose on purpose, so the record keeps it.
                        coordinateMocked = fix.isMock,
                        coordinateAcknowledged = false,
                    )
                }
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        locating = false,
                        error = UiText(R.string.mon_error_locate_unverified, listOf(error.readableMessageText())),
                    )
                }
            }
        }
    }

    fun setLatitude(value: String)   = setCoordinate { it.copy(latitude = value) }
    fun setLongitude(value: String)  = setCoordinate { it.copy(longitude = value) }
    fun setGpsAccuracy(value: String) = setCoordinate { it.copy(gpsAccuracy = value) }

    private fun setCoordinate(transform: (MonitorUiState) -> MonitorUiState) =
        _state.update {
            transform(it).copy(
                coordinateSource = CoordinateSource.MANUAL,
                coordinateMocked = false,
                coordinateAcknowledged = false,
                coordinateAckPrompt = false,
            )
        }

    fun removeEvidence(index: Int) {
        val current = _state.value
        val target = current.evidence.getOrNull(index) ?: return
        runCatching {
            val uri = target.uri
            if (uri.scheme == null || uri.scheme == "file") {
                val file = File(uri.path ?: return@runCatching)
                when {
                    deleteTemporaryCameraFile(file, context.cacheDir) -> Unit
                    isTemporaryVoiceFile(file, context.cacheDir) -> runCatching { file.delete() }
                }
            }
        }
        _state.update { it.copy(evidence = it.evidence.filterIndexed { i, _ -> i != index }) }
    }

    fun updateEvidenceTranscription(index: Int, transcription: String) = _state.update { current ->
        if (index !in current.evidence.indices) return@update current
        current.copy(
            evidence = current.evidence.mapIndexed { i, item ->
                if (i == index) item.copy(transcription = transcription.take(2000)) else item
            },
        )
    }

    /**
     * Preserves any location already carried by the selection. Current form
     * coordinates are attached only for a live camera capture explicitly flagged
     * with `attachCurrentLocation = true` — never blindly to gallery imports.
     */
    fun addEvidence(selection: EvidenceSelection, attachCurrentLocation: Boolean = false) = _state.update { current ->
        val item = if (attachCurrentLocation && selection.latitude == null) {
            selection.copy(latitude = current.latitude.toDoubleOrNull(), longitude = current.longitude.toDoubleOrNull())
        } else {
            selection
        }
        current.copy(evidence = current.evidence + item)
    }

    fun retryRecord(clientId: String) {
        viewModelScope.launch {
            try {
                repository.retryRecord(clientId)
                _state.update { it.copy(message = UiText(R.string.mon_msg_queued_retry), error = null) }
            } catch (error: Exception) {
                _state.update { it.copy(error = error.readableMessageText()) }
            }
        }
    }

    fun copyAsNewDraft(clientId: String) {
        viewModelScope.launch {
            try {
                repository.copyAsNewDraft(clientId)
                _state.update {
                    it.copy(
                        message = UiText(R.string.mon_msg_new_draft_saved),
                        error = null,
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(error = error.readableMessageText()) }
            }
        }
    }

    fun discardRecord(clientId: String) {
        viewModelScope.launch {
            try {
                repository.discardUnsyncedDraft(clientId)
                _state.update { it.copy(message = UiText(R.string.mon_msg_local_deleted), error = null) }
            } catch (error: Exception) {
                _state.update { it.copy(error = error.readableMessageText()) }
            }
        }
    }

    fun syncNow() {
        viewModelScope.launch {
            _state.update { it.copy(error = null, message = null) }
            try {
                val result = repository.syncPending()
                _state.update {
                    it.copy(
                        message = when (result) {
                            ke.co.baharilink.baharimrv.data.repository.SyncRunResult.EMPTY -> UiText(R.string.mon_msg_sync_empty)
                            ke.co.baharilink.baharimrv.data.repository.SyncRunResult.SUCCESS -> UiText(R.string.mon_msg_sync_success)
                            ke.co.baharilink.baharimrv.data.repository.SyncRunResult.RETRY -> UiText(R.string.mon_msg_sync_retry)
                            ke.co.baharilink.baharimrv.data.repository.SyncRunResult.FAILURE -> UiText(R.string.mon_msg_sync_failure)
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(error = error.readableMessageText()) }
            }
        }
    }

    fun save() {
        val current = _state.value
        viewModelScope.launch {
            _state.update { it.copy(saving = true, error = null, message = null) }
            try {
                // Checked before anything is written: an out-of-range coordinate saved here becomes
                // a record that can never sync, and the person holding the phone is already gone.
                validateCaptureGeometry(current.latitude, current.longitude, current.gpsAccuracy)
                    ?.let { throw CopyFailure(it) }
                val input = CaptureInput(
                    projectId = current.projectId,
                    plotId = current.plotId,
                    activityId = current.activityId,
                    latitude = required(current.latitude.toDoubleOrNull(), R.string.mon_err_latitude_required),
                    longitude = required(current.longitude.toDoubleOrNull(), R.string.mon_err_longitude_required),
                    gpsAccuracyMeters = required(current.gpsAccuracy.toDoubleOrNull(), R.string.mon_err_accuracy_required),
                    plantedCount = required(current.plantedCount.toIntOrNull(), R.string.mon_err_planted_count_required),
                    aliveCount = required(current.aliveCount.toIntOrNull(), R.string.mon_err_alive_count_required),
                    averageHeightMeters = required(current.averageHeight.toDoubleOrNull(), R.string.mon_err_average_height_required),
                    species = current.species,
                    methodologyVersion = current.methodologyVersion,
                    attested = current.attested,
                    observations = current.observations,
                    coordinateSource = current.coordinateSource.toStorageValue(),
                    locationMocked = current.coordinateMocked,
                    coordinateAcknowledged = current.coordinateAcknowledged,
                )
                if (coordinateAckReasons(current).isNotEmpty() && !current.coordinateAcknowledged) {
                    _state.update { it.copy(saving = false, coordinateAckPrompt = true) }
                    return@launch
                }
                val clientId = repository.saveCapture(input, current.evidence)
                // Record bytes are now copied into filesDir; clean app-owned temp captures only.
                withContext(Dispatchers.IO) {
                    current.evidence.forEach { item ->
                        if (item.uri.scheme == null || item.uri.scheme == "file") {
                            val file = File(item.uri.path.orEmpty())
                            deleteTemporaryCameraFile(file, context.cacheDir)
                            if (isTemporaryVoiceFile(file, context.cacheDir)) runCatching { file.delete() }
                        }
                    }
                }
                selection.select(current.projectId.trim())
                _state.update {
                    it.copy(
                        saving = false,
                        plotId = "",
                        latitude = "",
                        longitude = "",
                        gpsAccuracy = "",
                        coordinateSource = CoordinateSource.NONE,
                        coordinateMocked = false,
                        coordinateAcknowledged = false,
                        coordinateAckPrompt = false,
                        plantedCount = "",
                        aliveCount = "",
                        averageHeight = "",
                        species = "",
                        observations = "",
                        attested = false,
                        evidence = emptyList(),
                        message = UiText(R.string.mon_msg_saved_on_device, listOf(clientId)),
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(saving = false, error = error.readableMessageText()) }
            }
        }
    }

    /** The findings the gate saw for the coordinates currently in the form. */
    private fun coordinateAckReasons(state: MonitorUiState): List<CoordinateAckReason> =
        captureCoordinateAckReasons(
            accuracyMeters = state.gpsAccuracy.trim().toDoubleOrNull(),
            locationMocked = state.coordinateMocked,
        )

    /**
     * The dialog's reason line. Reads the form text, not the last fix: a monitor who typed a worse
     * accuracy over a good one is asked about the number that gets stored.
     */
    fun coordinateAckBody(): UiText {
        val reasons = coordinateAckReasons(_state.value).joinToString(" · ") { reason ->
            when (reason) {
                CoordinateAckReason.MOCKED_LOCATION -> context.getString(R.string.mon_coord_ack_reason_mock)
                CoordinateAckReason.LOW_ACCURACY -> context.getString(
                    R.string.mon_coord_ack_reason_accuracy,
                    LOW_ACCURACY_WARNING_METRES.toInt(),
                )
            }
        }
        return UiText(R.string.mon_coord_ack_body, listOf(reasons))
    }

    fun confirmCoordinateAcknowledgement() {
        _state.update { it.copy(coordinateAcknowledged = true, coordinateAckPrompt = false) }
        save()
    }

    /** Backing out leaves every field as it was; nothing has been written yet. */
    fun dismissCoordinateAcknowledgement() =
        _state.update { it.copy(coordinateAckPrompt = false) }
}
