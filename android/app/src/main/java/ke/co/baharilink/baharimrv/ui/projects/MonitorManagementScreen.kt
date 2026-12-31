package ke.co.baharilink.baharimrv.ui.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.MonitorDto
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.GroupHeading
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.orCopy
import ke.co.baharilink.baharimrv.ui.resolve
import ke.co.baharilink.baharimrv.ui.components.LoadingState
import ke.co.baharilink.baharimrv.ui.components.StatusDot
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.stateTone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MonitorManagementUiState(
    val monitors: LoadState<List<MonitorDto>> = LoadState.Loading,
    val message: UiText? = null,
)

@HiltViewModel
class MonitorManagementViewModel @Inject constructor(
    private val repository: ProjectRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(MonitorManagementUiState())
    val state = _state.asStateFlow()

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(monitors = LoadState.Loading, message = null) }
            try {
                _state.update { it.copy(monitors = LoadState.Success(repository.monitors())) }
            } catch (e: Exception) {
                _state.update { it.copy(monitors = LoadState.Error(UiText(R.string.proj_err_load_monitors))) }
            }
        }
    }

    fun assign(projectId: String, plotId: String, monitorId: String?) {
        viewModelScope.launch {
            try {
                repository.assignMonitor(projectId, plotId, monitorId)
                _state.update { it.copy(message = UiText(R.string.proj_msg_assignment_updated)) }
            } catch (e: Exception) {
                _state.update { it.copy(message = e.orCopy(UiText(R.string.proj_err_assignment_failed))) }
            }
        }
    }
}

@Composable
fun MonitorManagementScreen(
    projectId: String,
    plotId: String,
    onBack: () -> Unit,
    viewModel: MonitorManagementViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.load() }
    // The screen never receives the plot's stored assignedMonitorId (the ViewModel has no such
    // field), so the slot is tracked locally from the last request this screen made. Until the
    // list carries the plot, no card may claim a server-side assignment it cannot see.
    var assignedMonitorId by remember { mutableStateOf<String?>(null) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            BahariAppBar(
                title = stringResource(R.string.proj_monitor_title),
                subtitle = plotId.takeIf { it.isNotBlank() }?.let { stringResource(R.string.mon_chip_plot, it) },
                onBack = onBack,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.message?.let { message ->
                item(key = "message") {
                    GroupSheet {
                        Text(message.resolve(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.sheetRow(divider = false))
                    }
                }
            }

            item(key = "monitors-state") {
                when (val monitors = state.monitors) {
                    is LoadState.Loading -> LoadingState(stringResource(R.string.proj_loading_monitors))
                    is LoadState.Error -> EmptyState(UiText(R.string.home_value_unavailable), monitors.text)
                    is LoadState.Success<*> -> {
                        if ((monitors.data as List<MonitorDto>).isEmpty()) EmptyState(stringResource(R.string.proj_empty_no_monitors_title), stringResource(R.string.proj_empty_no_monitors_body))
                    }
                }
            }

            val monitors = ((state.monitors as? LoadState.Success<*>)?.data as? List<MonitorDto>) ?: emptyList()
            if (monitors.isNotEmpty()) {
                item(key = "monitors") {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        GroupHeading(stringResource(R.string.proj_monitors_heading, monitors.size))
                        GroupSheet {
                            monitors.forEachIndexed { index, monitor ->
                                MonitorRow(
                                    monitor = monitor,
                                    assigned = assignedMonitorId == monitor.id,
                                    projectId = projectId,
                                    plotId = plotId,
                                    viewModel = viewModel,
                                    divider = index > 0,
                                    onAssigned = { assignedMonitorId = it },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One monitor: who they are, the role the fetch already carries, and the single action the slot allows. */
@Composable
private fun MonitorRow(
    monitor: MonitorDto,
    assigned: Boolean,
    projectId: String,
    plotId: String,
    viewModel: MonitorManagementViewModel,
    divider: Boolean,
    onAssigned: (String?) -> Unit,
) {
    Column(modifier = Modifier.sheetRow(divider), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(monitor.displayName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusDot(monitor.status, tone = stateTone(monitor.status))
        }
        Text(
            "${monitor.email} · ${monitor.role}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (assigned) {
            // Clearing the slot is the same PATCH with an empty assignedMonitorId.
            OutlinedButton(
                onClick = {
                    viewModel.assign(projectId, plotId, null)
                    onAssigned(null)
                },
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text(stringResource(R.string.proj_action_unassign), color = MaterialTheme.colorScheme.error) }
        } else {
            Button(
                onClick = {
                    viewModel.assign(projectId, plotId, monitor.id)
                    onAssigned(monitor.id)
                },
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text(stringResource(R.string.proj_action_assign)) }
        }
    }
}
