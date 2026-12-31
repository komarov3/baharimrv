package ke.co.baharilink.baharimrv.ui.moduleentry

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.local.SessionMetadata
import ke.co.baharilink.baharimrv.data.repository.AuthGateway
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ModuleEntryUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val ready: Boolean = false,
    val session: SessionMetadata? = null,
    val network: String? = null,
)

@HiltViewModel
class ModuleEntryViewModel @Inject constructor(
    private val auth: AuthGateway,
    private val projects: ProjectRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ModuleEntryUiState())
    val state: StateFlow<ModuleEntryUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            auth.session.collect { sessionMeta ->
                _state.update {
                    it.copy(
                        loading = !sessionMeta.isAuthenticated,
                        error = null,
                        ready = sessionMeta.isAuthenticated,
                        session = if (sessionMeta.isAuthenticated) sessionMeta else null,
                        network = null,
                    )
                }
                if (sessionMeta.isAuthenticated) {
                    val network = try {
                        projects.identity().network
                    } catch (_: Exception) {
                        null
                    }
                    _state.update { current ->
                        if (current.session != null) current.copy(network = network) else current
                    }
                }
            }
        }
    }

    fun retry() {
        // Session is restored automatically by AuthRepository; nothing to do client-side.
    }
}
