package ke.co.baharilink.baharimrv.ui.planting

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import java.io.ByteArrayOutputStream
import java.util.Locale
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.remote.ConditionsDto
import ke.co.baharilink.baharimrv.data.remote.CreateActivityRequestDto
import ke.co.baharilink.baharimrv.data.remote.MethodologyDto
import ke.co.baharilink.baharimrv.data.remote.PlotDto
import ke.co.baharilink.baharimrv.data.remote.ProjectRowDto
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.readableMessageText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Fills a condition field from fetched data without clobbering text the user typed
 * by hand, unless they explicitly ask to apply live values (force = true).
 */
fun mergeAutofilledCondition(
    currentText: String,
    manuallyEdited: Boolean,
    fetchedSummary: String?,
    force: Boolean = false,
): String {
    if (fetchedSummary.isNullOrBlank()) return currentText
    return if (force || !manuallyEdited || currentText.isBlank()) fetchedSummary else currentText
}

/**
 * Structured numeric/labelled measurements persisted alongside the human-readable
 * condition strings, so proofs and downstream consumers can read exact values and
 * provenance rather than parsing prose.
 */
fun environmentalMeasurementFields(conditions: ConditionsDto?): Map<String, String> {
    if (conditions == null) return emptyMap()
    val fields = linkedMapOf<String, String>()
    val source = conditions.weather?.source ?: conditions.tide?.source
    if (!source.isNullOrBlank()) fields["conditionsSource"] = source
    if (!conditions.fetchedAt.isNullOrBlank()) fields["conditionsFetchedAt"] = conditions.fetchedAt!!
    conditions.weather?.let { w ->
        w.temperatureC?.let { fields["temperatureC"] = String.format(Locale.US, "%.1f", it) }
        w.humidityPct?.let { fields["humidityPct"] = it.toString() }
        w.windKph?.let { fields["windKph"] = String.format(Locale.US, "%.1f", it) }
        w.precipitationMm?.let { fields["precipitationMm"] = String.format(Locale.US, "%.2f", it) }
        w.weatherText?.takeIf { it.isNotBlank() }?.let { fields["weatherText"] = it }
    }
    conditions.tide?.let { t ->
        t.seaLevelHeightM?.let { fields["seaLevelHeightM"] = String.format(Locale.US, "%.2f", it) }
        t.state?.takeIf { it.isNotBlank() }?.let { fields["tideState"] = it }
        t.waveHeightM?.let { fields["waveHeightM"] = String.format(Locale.US, "%.2f", it) }
        t.seaSurfaceTempC?.let { fields["seaSurfaceTempC"] = String.format(Locale.US, "%.1f", it) }
    }
    return fields
}

data class PlantingActivityUiState(
    val projectId: String = "",
    val plotId: String = "",
    val availableProjects: List<ProjectRowDto> = emptyList(),
    val availablePlots: List<PlotDto> = emptyList(),
    val plotsLoading: Boolean = false,
    val availableMethodologies: List<MethodologyDto> = emptyList(),
    val methodologiesLoading: Boolean = false,
    val title: String = "",
    val species: String = "",
    val methodologyVersion: String = "",
    val reportingPeriodStart: String = "",
    val reportingPeriodEnd: String = "",
    val seedlingsPlanted: String = "",
    val weatherCondition: String = "",
    val tideCondition: String = "",
    val soilCondition: String = "",
    val notes: String = "",
    val conditionsLoading: Boolean = false,
    val conditionsAutoFilled: Boolean = false,
    val conditionsError: UiText? = null,
    val conditionsAttribution: String? = null,
    val conditionsFetchedAt: String? = null,
    val conditions: ConditionsDto? = null,
    val creating: Boolean = false,
    val createdActivityId: String? = null,
    val photos: List<PendingPhoto> = emptyList(),
    val uploading: Boolean = false,
    // anchoring step (after create)
    val anchoring: Boolean = false,
    val anchorStatus: String? = null,   // e.g. "anchored", "proof_pending"
    val explorerUrl: String? = null,
    val error: UiText? = null,
    val message: UiText? = null,
)

@HiltViewModel
class PlantingActivityViewModel @Inject constructor(
    private val repository: ProjectRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(PlantingActivityUiState())
    val state = _state.asStateFlow()

    private var weatherManuallyEdited = false
    private var tideManuallyEdited = false
    private var conditionsJob: Job? = null

    init {
        loadMethodologies()
        loadProjects()
    }

    private fun loadMethodologies() {
        _state.update { it.copy(methodologiesLoading = true) }
        viewModelScope.launch {
            try {
                val methods = repository.methodologies().items
                _state.update { it.copy(availableMethodologies = methods, methodologiesLoading = false) }
            } catch (_: Exception) {
                _state.update { it.copy(methodologiesLoading = false) }
            }
        }
    }

    fun setProjectId(value: String) {
        if (_state.value.projectId == value) return
        conditionsJob?.cancel()
        weatherManuallyEdited = false
        tideManuallyEdited = false
        _state.update {
            it.copy(
                projectId = value, plotId = "", availablePlots = emptyList(),
                weatherCondition = "", tideCondition = "", conditions = null,
                conditionsAutoFilled = false, conditionsError = null, conditionsLoading = false,
                conditionsAttribution = null, conditionsFetchedAt = null,
            )
        }
        if (value.isNotBlank()) loadPlots(value)
    }

    private fun loadProjects() {
        viewModelScope.launch {
            try {
                val rows = repository.projects().rows
                _state.update { it.copy(availableProjects = rows) }
            } catch (_: Exception) {}
        }
    }

    private fun loadPlots(projectId: String) {
        _state.update { it.copy(plotsLoading = true) }
        viewModelScope.launch {
            try {
                val dashboard = repository.dashboard(projectId)
                if (_state.value.projectId != projectId) return@launch
                _state.update { it.copy(availablePlots = dashboard.plots, plotsLoading = false) }
            } catch (_: Exception) {
                _state.update { it.copy(plotsLoading = false) }
            }
        }
    }

    fun setPlotId(value: String) {
        _state.update { it.copy(plotId = value) }
        if (value.isNotBlank()) fetchConditions(force = false)
    }

    fun setTitle(value: String) = _state.update { it.copy(title = value) }
    fun setSpecies(value: String)              = _state.update { it.copy(species = value) }
    fun setMethodologyVersion(value: String)   = _state.update { it.copy(methodologyVersion = value) }
    fun setReportingPeriodStart(value: String) = _state.update { it.copy(reportingPeriodStart = value) }
    fun setReportingPeriodEnd(value: String)   = _state.update { it.copy(reportingPeriodEnd = value) }
    fun setSeedlingsPlanted(value: String)     = _state.update { it.copy(seedlingsPlanted = value) }

    fun setWeatherCondition(value: String) {
        weatherManuallyEdited = true
        _state.update { it.copy(weatherCondition = value) }
    }

    fun setTideCondition(value: String) {
        tideManuallyEdited = true
        _state.update { it.copy(tideCondition = value) }
    }

    fun setSoilCondition(value: String) = _state.update { it.copy(soilCondition = value) }
    fun setNotes(value: String) = _state.update { it.copy(notes = value) }

    /**
     * Fetches live tide and weather for the selected plot. With force = true (the
     * explicit "Autofill / Refresh" button) the fetched summaries replace the two
     * text fields; otherwise manual edits are preserved.
     */
    fun fetchConditions(force: Boolean = false) {
        val current = _state.value
        val projectId = current.projectId
        val plotId = current.plotId
        if (projectId.isBlank() || plotId.isBlank()) {
            if (force) _state.update { it.copy(conditionsError = UiText(R.string.plant_cond_select_plot)) }
            return
        }
        conditionsJob?.cancel()
        if (force) {
            weatherManuallyEdited = false
            tideManuallyEdited = false
        }
        conditionsJob = viewModelScope.launch {
            _state.update { it.copy(conditionsLoading = true, conditionsError = null) }
            try {
                val cond = repository.conditions(projectId, plotId = plotId)
                val latest = _state.value
                if (latest.projectId != projectId || latest.plotId != plotId) return@launch
                val mergedWeather = mergeAutofilledCondition(latest.weatherCondition, weatherManuallyEdited, cond.weatherSummary, force)
                val mergedTide = mergeAutofilledCondition(latest.tideCondition, tideManuallyEdited, cond.tideSummary, force)
                if (force) {
                    weatherManuallyEdited = false
                    tideManuallyEdited = false
                }
                val filledAny = (!cond.weatherSummary.isNullOrBlank() && mergedWeather.isNotBlank()) ||
                    (!cond.tideSummary.isNullOrBlank() && mergedTide.isNotBlank())
                _state.update {
                    it.copy(
                        weatherCondition = mergedWeather,
                        tideCondition = mergedTide,
                        conditionsLoading = false,
                        conditions = cond,
                        conditionsAutoFilled = filledAny,
                        conditionsAttribution = cond.attribution,
                        conditionsFetchedAt = cond.fetchedAt,
                        conditionsError = when {
                            cond.weather == null && cond.tide == null -> UiText(R.string.plant_cond_unavailable_both)
                            cond.weather == null -> UiText(R.string.plant_cond_unavailable_weather)
                            cond.tide == null -> UiText(R.string.plant_cond_unavailable_tide)
                            else -> null
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (_state.value.plotId != plotId || _state.value.projectId != projectId) return@launch
                _state.update {
                    it.copy(
                        conditionsLoading = false,
                        conditionsError = e.readableMessageText(),
                    )
                }
            }
        }
    }

    fun addPhoto(photo: PendingPhoto) {
        val current = _state.value
        if (current.uploading || current.creating) return
        if (current.photos.size >= 10) { _state.update { it.copy(error = UiText(R.string.plant_err_max_photos)) }; return }
        if (photo.sizeBytes > 5 * 1024 * 1024) { _state.update { it.copy(error = UiText(R.string.plant_err_photo_size)) }; return }
        if (current.photos.none { it.uri == photo.uri }) _state.update { it.copy(photos = it.photos + photo) }
    }

    fun removePhoto(photo: PendingPhoto) {
        if (_state.value.uploading || _state.value.creating || photo.uploadedId != null) return
        _state.update { it.copy(photos = it.photos.filterNot { item -> item.uri == photo.uri }) }
    }

    fun retryPhotos() {
        val id = _state.value.createdActivityId ?: return
        if (_state.value.uploading) return
        viewModelScope.launch { uploadPhotos(id) }
    }

    private suspend fun uploadPhotos(activityId: String) {
        _state.update { it.copy(uploading = true) }
        try {
            for (photo in _state.value.photos.filter { it.uploadedId == null }) {
                _state.update { it.copy(photos = it.photos.map { p -> if (p.uri == photo.uri) p.copy(uploadStatus = "Uploading…", error = null) else p }) }
                try {
                    val result = withContext(Dispatchers.IO) {
                        val bytes = context.contentResolver.openInputStream(photo.uri)?.use { input ->
                            val output = ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                require(output.size() + read <= 5 * 1024 * 1024) { "Each photo must be 5 MB or smaller" }
                                output.write(buffer, 0, read)
                            }
                            output.toByteArray()
                        } ?: error(context.getString(R.string.plant_err_photo_inaccessible))
                        require(bytes.isNotEmpty()) { context.getString(R.string.plant_err_photo_empty) }
                        val mediaType = context.contentResolver.getType(photo.uri) ?: "application/octet-stream"
                        repository.uploadActivityPhoto(activityId, bytes, mediaType)
                    }
                    _state.update { it.copy(photos = it.photos.map { p -> if (p.uri == photo.uri) p.copy(uploadStatus = "Stored · SHA-256 checked by server", uploadedId = result.id, error = null) else p }) }
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) {
                    _state.update { it.copy(photos = it.photos.map { p -> if (p.uri == photo.uri) p.copy(uploadStatus = "Upload failed", error = e.readableMessageText()) else p }) }
                }
            }
        } finally { _state.update { it.copy(uploading = false) } }
    }

    fun create(measurements: Map<String, String> = emptyMap()) {
        val current = _state.value
        if (current.creating || current.createdActivityId != null) return
        if (current.title.codePointCount(0, current.title.length) > 120) { _state.update { it.copy(error = UiText(R.string.plant_err_name_too_long)) }; return }
        if (current.projectId.isBlank())          { _state.update { it.copy(error = UiText(R.string.plant_err_project)) }; return }
        if (current.plotId.isBlank())             { _state.update { it.copy(error = UiText(R.string.plant_cond_select_plot_short)) }; return }
        if (current.species.isBlank())            { _state.update { it.copy(error = UiText(R.string.plant_err_species)) }; return }
        if (current.methodologyVersion.isBlank()) { _state.update { it.copy(error = UiText(R.string.plant_err_methodology)) }; return }
        if (current.seedlingsPlanted.isBlank())   { _state.update { it.copy(error = UiText(R.string.plant_err_seedlings)) }; return }

        val mergedMeasurements = buildMap {
            putAll(measurements)
            put("weather", current.weatherCondition)
            put("tide", current.tideCondition)
            put("soil", current.soilCondition)
            put("notes", current.notes)
            putAll(environmentalMeasurementFields(current.conditions))
            put("seedlingsPlanted", current.seedlingsPlanted)
            put("species", current.species)
        }.filterValues { it.isNotBlank() }.ifEmpty { null }

        _state.update { it.copy(creating = true, anchoring = false, anchorStatus = null, explorerUrl = null, error = null, message = null) }
        viewModelScope.launch {
            try {
                // Step 1: create the activity
                val activity = repository.createActivity(
                    projectId = current.projectId,
                    request = CreateActivityRequestDto(
                        plotId = current.plotId,
                        activityType = "planting",
                        title = current.title.trim(),
                        methodologyVersion = current.methodologyVersion,
                        reportingPeriodStart = current.reportingPeriodStart.ifBlank { null },
                        reportingPeriodEnd   = current.reportingPeriodEnd.ifBlank { null },
                        measurements = mergedMeasurements,
                    ),
                )
                _state.update {
                    it.copy(
                        creating = false,
                        createdActivityId = activity.id,
                        anchoring = false,
                        message = UiText(R.string.plant_msg_saved_draft),
                    )
                }
                uploadPhotos(activity.id)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                _state.update { it.copy(creating = false, anchoring = false, error = e.readableMessageText()) }
            }
        }
    }
}
