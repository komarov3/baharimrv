package ke.co.baharilink.baharimrv.ui.monitor

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.local.MonitoringWithEvidence
import ke.co.baharilink.baharimrv.data.local.ProjectSelectionStore
import ke.co.baharilink.baharimrv.data.local.SessionMetadataStore
import ke.co.baharilink.baharimrv.data.remote.MethodologyDto
import ke.co.baharilink.baharimrv.data.remote.PlotDto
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
import ke.co.baharilink.baharimrv.location.DeviceLocationRepository
import ke.co.baharilink.baharimrv.location.cleanupOldCaptureTempFiles
import ke.co.baharilink.baharimrv.location.deleteTemporaryCameraFile
import ke.co.baharilink.baharimrv.location.isTemporaryVoiceFile
import ke.co.baharilink.baharimrv.ui.components.readableMessage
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

data class MonitorUiState(
    val projectId: String = "",
    val plotId: String = "",
    val activityId: String = "",
    val methodologyVersion: String = "",
    val latitude: String = "",
    val longitude: String = "",
    val gpsAccuracy: String = "",
    val coordinateSource: CoordinateSource = CoordinateSource.NONE,
    val plantedCount: String = "",
    val aliveCount: String = "",
    val averageHeight: String = "",
    val species: String = "",
    val observations: String = "",
    val attested: Boolean = false,
    val evidence: List<EvidenceSelection> = emptyList(),
    val records: List<MonitoringWithEvidence> = emptyList(),
    val pendingCount: Int = 0,
    val pendingEvidenceCount: Int = 0,
    val failedEvidenceCount: Int = 0,
    val conflictCount: Int = 0,
    val failedCount: Int = 0,
    val offlineNotice: String? = null,
    val locating: Boolean = false,
    val saving: Boolean = false,
    val recording: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    // dropdowns
    val availableProjects: List<ProjectRowDto> = emptyList(),
    val availablePlots: List<PlotDto> = emptyList(),
    val availableActivities: List<ProjectActivityDto> = emptyList(),
    val availableMethodologies: List<MethodologyDto> = emptyList(),
    val projectsLoading: Boolean = false,
    val plotsLoading: Boolean = false,
    val activitiesLoading: Boolean = false,
    val methodologiesLoading: Boolean = false,
)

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

    private val referenceIssues = LinkedHashMap<String, String>()
    private var lastLoadedProjectId: String? = null

    init {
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

    private fun noteReferenceIssue(source: String, message: String?) {
        if (message == null) referenceIssues.remove(source) else referenceIssues[source] = message
        val combined = referenceIssues.values.distinct().joinToString(" ").ifBlank { null }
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
                noteReferenceIssue("projects", "Projects could not be refreshed (${error.readableMessage()})")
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
                noteReferenceIssue("methodologies", "Methodologies could not be refreshed (${error.readableMessage()})")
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
            var plotsError: String? = null
            try {
                val plots = projectRepository.loadCachedPlots(projectId)
                _state.update { current ->
                    if (current.projectId == projectId) current.copy(availablePlots = plots.value, plotsLoading = false) else current.copy(plotsLoading = false)
                }
                noteReferenceIssue("plots", plots.notice)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                plotsError = error.readableMessage()
                _state.update { it.copy(plotsLoading = false) }
                noteReferenceIssue("plots", "Plots could not be loaded: $plotsError")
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
                noteReferenceIssue("activities", "Activities could not be loaded: ${error.readableMessage()}")
            }

            // Merge server-submitted history for this project's activities (bounded to 10).
            val currentUserId = runCatching { sessionMetadata.session.firstOrNull()?.subject?.takeIf { it.isNotBlank() } }.getOrNull()
            val merged = runCatching {
                repository.mergeServerHistory(
                    activityIds = activities.map { it.id },
                    projectId = projectId,
                    currentUserId = currentUserId,
                    plotIdByActivityId = activities.associate { it.id to it.plotId },
                )
            }.getOrDefault(false)
            if (merged) noteReferenceIssue("history", null)
        }
    }

    fun update(transform: (MonitorUiState) -> MonitorUiState) = _state.update(transform)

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
                    )
                }
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        locating = false,
                        error = "${error.readableMessage()} Coordinates in Plot & GPS are marked unverified until a device fix is read.",
                    )
                }
            }
        }
    }

    fun setLatitude(value: String)   = setCoordinate { it.copy(latitude = value) }
    fun setLongitude(value: String)  = setCoordinate { it.copy(longitude = value) }
    fun setGpsAccuracy(value: String) = setCoordinate { it.copy(gpsAccuracy = value) }

    private fun setCoordinate(transform: (MonitorUiState) -> MonitorUiState) =
        _state.update { transform(it).copy(coordinateSource = CoordinateSource.MANUAL) }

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
                _state.update { it.copy(message = "Queued for sync retry", error = null) }
            } catch (error: Exception) {
                _state.update { it.copy(error = error.readableMessage()) }
            }
        }
    }

    fun copyAsNewDraft(clientId: String) {
        viewModelScope.launch {
            try {
                repository.copyAsNewDraft(clientId)
                _state.update {
                    it.copy(
                        message = "New draft saved — original conflict kept until you discard it",
                        error = null,
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(error = error.readableMessage()) }
            }
        }
    }

    fun discardRecord(clientId: String) {
        viewModelScope.launch {
            try {
                repository.discardUnsyncedDraft(clientId)
                _state.update { it.copy(message = "Local draft and its local media were deleted", error = null) }
            } catch (error: Exception) {
                _state.update { it.copy(error = error.readableMessage()) }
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
                            ke.co.baharilink.baharimrv.data.repository.SyncRunResult.EMPTY -> "Nothing queued to sync"
                            ke.co.baharilink.baharimrv.data.repository.SyncRunResult.SUCCESS -> "Sync complete"
                            ke.co.baharilink.baharimrv.data.repository.SyncRunResult.RETRY -> "Some items still pending — retry queued"
                            ke.co.baharilink.baharimrv.data.repository.SyncRunResult.FAILURE -> "Some items could not sync — review failed records"
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(error = error.readableMessage()) }
            }
        }
    }

    fun save() {
        val current = _state.value
        viewModelScope.launch {
            _state.update { it.copy(saving = true, error = null, message = null) }
            try {
                val input = CaptureInput(
                    projectId = current.projectId,
                    plotId = current.plotId,
                    activityId = current.activityId,
                    latitude = requireNotNull(current.latitude.toDoubleOrNull()) { "Latitude is required" },
                    longitude = requireNotNull(current.longitude.toDoubleOrNull()) { "Longitude is required" },
                    gpsAccuracyMeters = requireNotNull(current.gpsAccuracy.toDoubleOrNull()) { "Location accuracy is required" },
                    plantedCount = requireNotNull(current.plantedCount.toIntOrNull()) { "Planted count is required" },
                    aliveCount = requireNotNull(current.aliveCount.toIntOrNull()) { "Alive count is required" },
                    averageHeightMeters = requireNotNull(current.averageHeight.toDoubleOrNull()) { "Average height is required" },
                    species = current.species,
                    methodologyVersion = current.methodologyVersion,
                    attested = current.attested,
                    observations = current.observations,
                    coordinateSource = current.coordinateSource.toStorageValue(),
                )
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
                        plantedCount = "",
                        aliveCount = "",
                        averageHeight = "",
                        species = "",
                        observations = "",
                        attested = false,
                        evidence = emptyList(),
                        message = "Saved on device as $clientId. Sync will run when the network is available.",
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(saving = false, error = error.readableMessage()) }
            }
        }
    }
}
