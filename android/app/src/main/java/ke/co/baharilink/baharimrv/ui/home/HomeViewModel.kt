package ke.co.baharilink.baharimrv.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.local.ProjectSelectionStore
import ke.co.baharilink.baharimrv.data.local.SessionMetadataStore
import ke.co.baharilink.baharimrv.data.local.capabilities
import ke.co.baharilink.baharimrv.data.remote.DashboardDto
import ke.co.baharilink.baharimrv.data.remote.NdviChangeDto
import ke.co.baharilink.baharimrv.data.remote.ProjectsResponse
import ke.co.baharilink.baharimrv.data.remote.WalletDto
import ke.co.baharilink.baharimrv.data.repository.NotificationRepository
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.readableMessageText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val projects: LoadState<ProjectsResponse>? = null,
    val projectId: String = "",
    val dashboard: LoadState<DashboardDto>? = null,
    val wallet: LoadState<WalletDto>? = null,
    val satelliteChange: LoadState<NdviChangeDto?> = LoadState.Success(null),
    val choosing: Boolean = false,
    val canCreateProjects: Boolean = false,

    /** Unacknowledged rows in the in-app feed, counted by the server rather than this page. */
    val unreadNotifications: Int = 0,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val repository: ProjectRepository,
    private val notifications: NotificationRepository,
    private val selection: ProjectSelectionStore,
    private val metadataStore: SessionMetadataStore,
) : ViewModel() {
    private val _state = MutableStateFlow(HomeUiState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            metadataStore.session.collect { session ->
                _state.update { it.copy(canCreateProjects = session.capabilities.canCreateProjects) }
            }
        }
        viewModelScope.launch {
            selection.selectedProjectId.collect { id ->
                val current = _state.value
                if (current.projectId == id || (current.projectId.isNotBlank() && current.dashboard != null)) return@collect
                _state.update { it.copy(projectId = id) }
                if (id.isNotBlank()) load()
                if (current.projects == null) loadProjects()
            }
        }
        loadProjects()
        refreshUnreadNotifications()
    }

    fun updateProjectId(value: String) = _state.update { it.copy(projectId = value) }

    fun chooseProject() = _state.update { it.copy(choosing = true) }

    fun cancelChoosing() = _state.update { it.copy(choosing = false) }

    fun selectProject(id: String) {
        _state.update { it.copy(projectId = id, choosing = false, dashboard = null, wallet = null, satelliteChange = LoadState.Success(null)) }
        load()
    }

    fun loadProjects() {
        viewModelScope.launch {
            _state.update { it.copy(projects = LoadState.Loading) }
            try {
                _state.update { it.copy(projects = LoadState.Success(repository.projects())) }
            } catch (error: Exception) {
                _state.update { it.copy(projects = LoadState.Error(error.readableMessageText())) }
            }
        }
    }

    fun load() {
        val id = _state.value.projectId.trim()
        if (id.isBlank()) {
            _state.update { it.copy(dashboard = LoadState.Error(UiText(R.string.home_err_no_project_selected))) }
            return
        }
        _state.update { it.copy(dashboard = LoadState.Loading) }
        loadWallet(id)
        viewModelScope.launch {
            selection.select(id)
            try {
                coroutineScope {
                    val dashboardDeferred = async { runCatching { repository.dashboard(id) } }
                    val changeDeferred = async { runCatching { repository.satelliteChange(id) } }
                    val dashboardResult = dashboardDeferred.await()
                    val changeResult = changeDeferred.await()
                    dashboardResult.onSuccess { dashboard ->
                        _state.update {
                            it.copy(
                                dashboard = LoadState.Success(dashboard),
                                satelliteChange = LoadState.Success(changeResult.getOrNull()),
                            )
                        }
                    }.onFailure { error ->
                        _state.update { it.copy(dashboard = LoadState.Error(error.readableMessageText())) }
                    }
                }
            } catch (error: Exception) {
                _state.update { it.copy(dashboard = LoadState.Error(error.readableMessageText())) }
            }
        }
    }

    fun loadWallet() = loadWallet(_state.value.projectId.trim())

    private fun loadWallet(projectId: String) {
        if (projectId.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(wallet = LoadState.Loading) }
            try {
                _state.update { it.copy(wallet = LoadState.Success(repository.wallet(projectId))) }
            } catch (error: Exception) {
                _state.update { it.copy(wallet = LoadState.Error(error.readableMessageText())) }
            }
        }
    }

    /**
     * Badge only, re-read whenever the dashboard becomes visible again — including on the way back
     * from the feed, where rows may have been acknowledged. A failure keeps the last count rather than
     * dropping to zero, which would claim there is nothing to read when the read itself is what
     * failed; opening the feed reports the same fault with a retry.
     */
    fun refreshUnreadNotifications() {
        viewModelScope.launch {
            try {
                _state.update { it.copy(unreadNotifications = notifications.unreadCount()) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Best-effort: the bell stays tappable and the feed states its own error.
            }
        }
    }
}
