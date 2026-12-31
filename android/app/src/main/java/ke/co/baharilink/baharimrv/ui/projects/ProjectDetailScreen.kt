package ke.co.baharilink.baharimrv.ui.projects

import androidx.compose.foundation.layout.Arrangement
import ke.co.baharilink.baharimrv.ui.resolve
import ke.co.baharilink.baharimrv.ui.components.readableMessageText
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.ProjectActivityDto
import ke.co.baharilink.baharimrv.data.remote.DashboardDto
import ke.co.baharilink.baharimrv.data.remote.PlotDto
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.GroupHeading
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.LoadingState
import ke.co.baharilink.baharimrv.ui.components.SheetDefRow
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.groupThousands
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.stateTone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProjectDetailUiState(
    val dashboard: LoadState<DashboardDto> = LoadState.Loading,
    val activities: LoadState<List<ProjectActivityDto>> = LoadState.Loading,
    val weather: UiText = UiText(R.string.proj_detail_loading_value),
    val salinity: UiText = UiText(R.string.proj_detail_loading_value),
    val satelliteS1: UiText = UiText(R.string.proj_detail_loading_value),
    val satelliteS2: UiText = UiText(R.string.proj_detail_loading_value),
    val message: UiText? = null,
    val error: UiText? = null,
)

@HiltViewModel
class ProjectDetailViewModel @Inject constructor(
    private val repository: ProjectRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ProjectDetailUiState())
    val state = _state.asStateFlow()

    fun load(projectId: String) {
        viewModelScope.launch {
            _state.update { it.copy(dashboard = LoadState.Loading, activities = LoadState.Loading) }
            try {
                _state.update { it.copy(dashboard = LoadState.Success(repository.dashboard(projectId))) }
            } catch (e: Exception) {
                _state.update { it.copy(dashboard = LoadState.Error(UiText(R.string.proj_err_load_dashboard))) }
            }
            try {
                _state.update { it.copy(activities = LoadState.Success(repository.activities(projectId))) }
            } catch (e: Exception) {
                _state.update { it.copy(activities = LoadState.Error(UiText(R.string.proj_err_load_activities))) }
            }
            try {
                val w = repository.weather(projectId)
                _state.update {
                    it.copy(
                        weather = UiText(
                            R.string.proj_detail_weather_value,
                            listOf(
                                w.temperatureC ?: "--",
                                w.humidityPct ?: "--",
                                w.windKph ?: "--",
                                w.source ?: "open-meteo",
                            ),
                        ),
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(weather = UiText(R.string.proj_detail_weather_unavailable)) }
            }
            try {
                val sal = repository.salinity(projectId)
                _state.update {
                    it.copy(
                        salinity = if (sal.salinityPpt != null) {
                            UiText(R.string.proj_detail_salinity_value, listOf(sal.salinityPpt, sal.source ?: "unavailable"))
                        } else {
                            UiText(R.string.proj_detail_salinity_unavailable)
                        },
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(salinity = UiText(R.string.proj_detail_salinity_unavailable)) }
            }
            try {
                repository.satelliteLatest(projectId, "S1")
                _state.update { it.copy(satelliteS1 = UiText(R.string.proj_detail_s1_fetched)) }
            } catch (e: Exception) {
                _state.update { it.copy(satelliteS1 = UiText(R.string.proj_detail_satellite_unavailable)) }
            }
            try {
                repository.satelliteLatest(projectId, "S2")
                _state.update { it.copy(satelliteS2 = UiText(R.string.proj_detail_s2_fetched)) }
            } catch (e: Exception) {
                _state.update { it.copy(satelliteS2 = UiText(R.string.proj_detail_satellite_unavailable)) }
            }
        }
    }

    fun setArchived(projectId: String, archived: Boolean) {
        viewModelScope.launch {
            _state.update { it.copy(error = null, message = null) }
            try {
                if (archived) repository.archiveProject(projectId) else repository.unarchiveProject(projectId)
                _state.update {
                    it.copy(
                        message = if (archived) UiText(R.string.proj_msg_project_archived)
                        else UiText(R.string.proj_msg_project_restored),
                    )
                }
                load(projectId)
            } catch (e: Exception) {
                _state.update { it.copy(error = e.readableMessageText()) }
            }
        }
    }

    fun deletePlot(projectId: String, plotId: String) {
        viewModelScope.launch {
            _state.update { it.copy(error = null, message = null) }
            try {
                repository.deletePlot(projectId, plotId)
                _state.update { it.copy(message = UiText(R.string.proj_msg_plot_removed)) }
                load(projectId)
            } catch (e: Exception) {
                _state.update { it.copy(error = e.readableMessageText()) }
            }
        }
    }
}

@Composable
fun ProjectDetailScreen(
    projectId: String,
    onBack: () -> Unit,
    onAddPlot: () -> Unit,
    onAddActivity: () -> Unit,
    onManageMonitors: (String) -> Unit,
    onEditProject: () -> Unit,
    onEditPlot: (String) -> Unit,
    viewModel: ProjectDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val dashboardData = (state.dashboard as? LoadState.Success<*>)?.data as? DashboardDto
    val archivedNow = dashboardData?.project?.status == "archived"
    var confirmArchive by remember { mutableStateOf(false) }
    var plotToDelete by remember { mutableStateOf<PlotDto?>(null) }
    LaunchedEffect(projectId) { viewModel.load(projectId) }

    Column(modifier = Modifier.fillMaxSize()) {
        // "Project detail" and the project name both already exist; only their slots change, so
        // which project is open stays visible while the summary scrolls.
        BahariAppBar(
            title = stringResource(R.string.proj_detail_title),
            subtitle = dashboardData?.project?.name,
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.message?.let { msg ->
                item { Text(msg.resolve(), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
            }
            state.error?.let { err ->
                item { Text(err.resolve(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
            when (val d = state.dashboard) {
                is LoadState.Loading -> item { LoadingState(stringResource(R.string.proj_loading_project)) }
                is LoadState.Error -> item { ErrorState(d.text) }
                is LoadState.Success<*> -> {
                    val dash = d.data as DashboardDto
                    val archived = dash.project.status == "archived"
                    item {
                        GroupSheet {
                            Row(
                                modifier = Modifier.fillMaxWidth().sheetRow(divider = false),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(dash.project.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                if (archived) StatusChip(stringResource(R.string.proj_status_archived), tone = ChipTone.NEUTRAL)
                            }
                            SheetDefRow(stringResource(R.string.home_provenance_methodology), dash.project.methodology ?: "—")
                            SheetDefRow(stringResource(R.string.proj_row_sites), groupThousands(dash.project.siteCount.toString()))
                            SheetDefRow(
                                stringResource(R.string.proj_group_boundary),
                                if (dash.project.boundary != null) stringResource(R.string.proj_boundary_set)
                                else stringResource(R.string.plant_date_not_set),
                            )
                            SheetDefRow(stringResource(R.string.plant_opt_weather), state.weather.resolve())
                            SheetDefRow(stringResource(R.string.proj_row_salinity), state.salinity.resolve())
                            SheetDefRow(stringResource(R.string.proj_row_sentinel_1), state.satelliteS1.resolve())
                            SheetDefRow(stringResource(R.string.proj_row_sentinel_2), state.satelliteS2.resolve())
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!archived) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = onAddPlot, modifier = Modifier.weight(1f).height(48.dp)) { Text(stringResource(R.string.proj_add_plot_title)) }
                                    Button(onClick = onAddActivity, modifier = Modifier.weight(1f).height(48.dp)) { Text(stringResource(R.string.proj_activity_title)) }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = onEditProject, modifier = Modifier.weight(1f).height(48.dp), enabled = !archived) { Text(stringResource(R.string.proj_action_edit_project)) }
                                OutlinedButton(onClick = { confirmArchive = true }, modifier = Modifier.weight(1f).height(48.dp)) { Text(if (archived) stringResource(R.string.proj_action_restore) else stringResource(R.string.proj_action_archive)) }
                            }
                        }
                    }
                    item { GroupHeading(stringResource(R.string.proj_group_plots)) }
                    if (dash.plots.isNotEmpty()) {
                        item {
                            GroupSheet {
                                dash.plots.forEachIndexed { index, plot ->
                                    Column(
                                        modifier = Modifier.fillMaxWidth().sheetRow(index > 0),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                plot.label,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                fontFamily = FontFamily.Monospace,
                                                modifier = Modifier.weight(1f),
                                            )
                                            StatusChip(plot.status, tone = stateTone(plot.status))
                                        }
                                        Text("${plot.latitude}, ${plot.longitude}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        if (plot.boundary != null) {
                                            Text(stringResource(R.string.proj_plot_surveyed_outline), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(onClick = { onEditPlot(plot.id) }, modifier = Modifier.weight(1f).height(44.dp), enabled = !archived) { Text(stringResource(R.string.proj_action_edit)) }
                                            OutlinedButton(onClick = { plotToDelete = plot }, modifier = Modifier.weight(1f).height(44.dp), enabled = !archived) { Text(stringResource(R.string.proj_action_delete)) }
                                            // Assignment targets one plot, so the entry lives on the plot row.
                                            // Left enabled while archived, matching the report frame.
                                            OutlinedButton(onClick = { onManageMonitors(plot.id) }, modifier = Modifier.weight(1f).height(44.dp)) { Text(stringResource(R.string.onboarding_stat_monitors)) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (dash.plots.isEmpty()) item { EmptyState(stringResource(R.string.proj_empty_no_plots_title), stringResource(R.string.proj_empty_no_plots_body)) }
                }
            }
            item { GroupHeading(stringResource(R.string.proj_group_activities)) }
            when (val a = state.activities) {
                is LoadState.Loading -> item { LoadingState(stringResource(R.string.mon_loading_activities)) }
                is LoadState.Error -> item { ErrorState(a.text) }
                is LoadState.Success<*> -> {
                    val activities = (a.data as? List<ProjectActivityDto>) ?: emptyList()
                    if (activities.isEmpty()) item { EmptyState(stringResource(R.string.proj_empty_no_activities_title), stringResource(R.string.proj_empty_no_activities_body)) }
                    if (activities.isNotEmpty()) {
                        item {
                            GroupSheet {
                                activities.forEachIndexed { index, act ->
                                    Column(
                                        modifier = Modifier.fillMaxWidth().sheetRow(index > 0),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                act.activityType,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                fontFamily = FontFamily.Monospace,
                                                modifier = Modifier.weight(1f),
                                            )
                                            StatusChip(act.status, tone = stateTone(act.status))
                                        }
                                        Text(stringResource(R.string.proj_detail_period_range, act.periodStart ?: "—", act.periodEnd ?: "—"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmArchive) {
        AlertDialog(
            onDismissRequest = { confirmArchive = false },
            title = { Text(if (archivedNow) stringResource(R.string.proj_dialog_restore_title) else stringResource(R.string.proj_dialog_archive_title)) },
            text = {
                Text(
                    if (archivedNow) stringResource(R.string.proj_dialog_restore_body)
                    else stringResource(R.string.proj_dialog_archive_body),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmArchive = false
                    viewModel.setArchived(projectId, !archivedNow)
                }) { Text(if (archivedNow) stringResource(R.string.proj_action_restore) else stringResource(R.string.proj_action_archive)) }
            },
            dismissButton = { TextButton(onClick = { confirmArchive = false }) { Text(stringResource(R.string.market_action_cancel)) } },
        )
    }

    plotToDelete?.let { plot ->
        AlertDialog(
            onDismissRequest = { plotToDelete = null },
            title = { Text(stringResource(R.string.proj_dialog_delete_plot_title, plot.label)) },
            text = { Text(stringResource(R.string.proj_dialog_delete_plot_body)) },
            confirmButton = {
                TextButton(onClick = {
                    plotToDelete = null
                    viewModel.deletePlot(projectId, plot.id)
                }) { Text(stringResource(R.string.proj_action_delete)) }
            },
            dismissButton = { TextButton(onClick = { plotToDelete = null }) { Text(stringResource(R.string.market_action_cancel)) } },
        )
    }
}
