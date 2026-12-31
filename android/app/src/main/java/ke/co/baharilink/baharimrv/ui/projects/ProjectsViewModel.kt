package ke.co.baharilink.baharimrv.ui.projects

import androidx.lifecycle.ViewModel
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.uiLiteral
import ke.co.baharilink.baharimrv.ui.components.readableMessageText
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonParser
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.local.SessionMetadataStore
import ke.co.baharilink.baharimrv.data.local.capabilities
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
    val canCreateProjects: Boolean = false,
    val createTouchedFields: Set<String> = emptySet(),
    val createSubmitAttempted: Boolean = false,
    val creating: Boolean = false,
    val createError: UiText? = null,
    val createdProjectId: String? = null,
)

@HiltViewModel
class ProjectsViewModel @Inject constructor(
    private val repository: ProjectRepository,
    private val metadataStore: SessionMetadataStore,
) : ViewModel() {
    private val _state = MutableStateFlow(ProjectsUiState())
    val state = _state.asStateFlow()

    init {
        // project.go refuses a create from any role but manager or admin, so the form follows that rule.
        viewModelScope.launch {
            metadataStore.session.collect { session ->
                _state.update { it.copy(canCreateProjects = session.capabilities.canCreateProjects) }
            }
        }
        load()
        loadMethodologies()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(projects = LoadState.Loading) }
            try {
                _state.update { it.copy(projects = LoadState.Success(repository.projects().rows)) }
            } catch (error: Exception) {
                _state.update { it.copy(projects = LoadState.Error(projectServerMessageText(error))) }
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
                        createError = UiText(R.string.proj_err_methodologies_detail, listOf(projectServerMessageText(e))),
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
                UiText(R.string.proj_err_methodologies_loading)
        }
        if (errors.isNotEmpty()) {
            _state.update {
                it.copy(
                    createSubmitAttempted = true,
                    createTouchedFields = it.createTouchedFields + errors.keys,
                    createError = UiText(R.string.proj_err_fields_incomplete),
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
                    it.copy(creating = false, createError = projectServerMessageText(error))
                }
            }
        }
    }

    fun clearCreated() = _state.update { it.copy(createdProjectId = null) }
}

/** The message the API body carried, composed the way the surface has always shown it, or null. */
private fun serverStatedProjectError(error: HttpException): String? {
    val raw = runCatching { error.response()?.errorBody()?.string() }.getOrNull() ?: return null
    val serverMessage = runCatching {
        val root = JsonParser.parseString(raw).asJsonObject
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
    return serverMessage?.takeIf { it.isNotBlank() }
}

/**
 * What the server stated rides through verbatim; the sentences this app chose name resources so a
 * language switch re-renders them.
 */
internal fun projectServerMessageText(error: Throwable): UiText {
    if (error is HttpException) {
        return serverStatedProjectError(error)?.let { uiLiteral(it) }
            ?: UiText(R.string.common_err_http, listOf(error.code()))
    }
    return error.readableMessageText()
}
