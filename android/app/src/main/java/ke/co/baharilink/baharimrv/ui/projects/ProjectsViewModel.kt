package ke.co.baharilink.baharimrv.ui.projects

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonParser
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.remote.CreatePlotRequestDto
import ke.co.baharilink.baharimrv.data.remote.MethodologyDto
import ke.co.baharilink.baharimrv.data.remote.ProjectRowDto
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.domain.CreateProjectFormState
import ke.co.baharilink.baharimrv.domain.applyConservationTypeChange
import ke.co.baharilink.baharimrv.domain.parseProjectSiteNames
import ke.co.baharilink.baharimrv.domain.reconcileMethodologySelection
import ke.co.baharilink.baharimrv.domain.validateProjectForm
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.readableMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException

data class ProjectsUiState(
    val projects: LoadState<List<ProjectRowDto>> = LoadState.Loading,
    val methodologies: List<MethodologyDto> = emptyList(),
    val methodologiesLoaded: Boolean = false,
    val createForm: CreateProjectFormState = CreateProjectFormState(),
    val createTouchedFields: Set<String> = emptySet(),
    val createSubmitAttempted: Boolean = false,
    val creating: Boolean = false,
    val createError: String? = null,
    val createdProjectId: String? = null,
)

@HiltViewModel
class ProjectsViewModel @Inject constructor(
    private val repository: ProjectRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ProjectsUiState())
    val state = _state.asStateFlow()

    init {
        load()
        loadMethodologies()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(projects = LoadState.Loading) }
            try {
                _state.update { it.copy(projects = LoadState.Success(repository.projects().rows)) }
            } catch (error: Exception) {
                _state.update { it.copy(projects = LoadState.Error(projectServerMessage(error))) }
            }
        }
    }

    fun loadMethodologies() {
        viewModelScope.launch {
            try {
                val items = repository.methodologies().items
                _state.update { current ->
                    current.copy(
                        methodologies = items,
                        methodologiesLoaded = true,
                        createForm = current.createForm.copy(
                            methodologyId = reconcileMethodologySelection(
                                current.createForm.methodologyId,
                                items.map { it.id },
                            ),
                        ),
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        methodologiesLoaded = false,
                        createError = "Could not load methodologies: ${projectServerMessage(e)}",
                    )
                }
            }
        }
    }

    fun updateCreateForm(transform: (CreateProjectFormState) -> CreateProjectFormState) {
        _state.update { it.copy(createForm = transform(it.createForm)) }
    }

    fun setCreateConservationType(type: String) {
        updateCreateForm { form -> applyConservationTypeChange(form, type) }
    }

    fun markCreateFieldTouched(field: String) {
        _state.update { it.copy(createTouchedFields = it.createTouchedFields + field) }
    }

    fun createProject() {
        val current = _state.value
        if (current.creating) return
        val form = current.createForm
        val methodologyIds = if (current.methodologiesLoaded) current.methodologies.map { it.id } else null
        val errors = validateProjectForm(form, methodologyIds).toMutableMap()
        if (!current.methodologiesLoaded) {
            errors[ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_METHODOLOGY] =
                "Methodologies are still loading; wait for them to load before creating a project."
        }
        if (errors.isNotEmpty()) {
            _state.update {
                it.copy(
                    createSubmitAttempted = true,
                    createTouchedFields = it.createTouchedFields + errors.keys,
                    createError = "Complete the required project fields before submitting.",
                )
            }
            return
        }

        val siteList = parseProjectSiteNames(form.sites)
        val plot = CreatePlotRequestDto(
            siteName = form.plotSite.trim(),
            code = form.plotCode.trim(),
            latitude = form.latitude.trim().toDouble(),
            longitude = form.longitude.trim().toDouble(),
            areaHectares = form.areaHectares.trim(),
        )

        viewModelScope.launch {
            _state.update {
                it.copy(
                    creating = true,
                    createSubmitAttempted = true,
                    createError = null,
                    createdProjectId = null,
                )
            }
            try {
                val response = repository.createProject(
                    name = form.name.trim(),
                    methodologyId = form.methodologyId.trim(),
                    conservationType = form.conservationType.trim(),
                    communityGroup = form.communityGroup.trim(),
                    species = form.species.trim(),
                    communityShareBasisPoints = form.communityShareBasisPoints.trim().toInt(),
                    sites = siteList,
                    plots = listOf(plot),
                    county = form.county,
                    region = form.region,
                )
                _state.update {
                    it.copy(
                        creating = false,
                        createdProjectId = response.id,
                        createForm = CreateProjectFormState(),
                        createTouchedFields = emptySet(),
                        createSubmitAttempted = false,
                    )
                }
                load()
            } catch (error: Exception) {
                _state.update {
                    it.copy(creating = false, createError = projectServerMessage(error))
                }
            }
        }
    }

    fun clearCreated() = _state.update { it.copy(createdProjectId = null) }
}

internal fun projectServerMessage(error: Throwable): String {
    if (error is HttpException) {
        val raw = runCatching { error.response()?.errorBody()?.string() }.getOrNull()
        val serverMessage = raw?.let { body ->
            runCatching {
                val root = JsonParser.parseString(body).asJsonObject
                val errorObject = root.get("error")?.takeIf { it.isJsonObject }?.asJsonObject
                val message = (errorObject?.get("message") ?: root.get("message"))
                    ?.takeIf { it.isJsonPrimitive }?.asString
                val code = (errorObject?.get("code") ?: root.get("code"))
                    ?.takeIf { it.isJsonPrimitive }?.asString
                when {
                    !message.isNullOrBlank() && !code.isNullOrBlank() -> "$message ($code)"
                    !message.isNullOrBlank() -> message
                    else -> null
                }
            }.getOrNull()
        }
        if (!serverMessage.isNullOrBlank()) return serverMessage
    }
    return error.readableMessage()
}
