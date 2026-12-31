package ke.co.baharilink.baharimrv.ui.planting

import androidx.compose.foundation.layout.*
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.resolve
import ke.co.baharilink.baharimrv.ui.components.readableMessageText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.ActivityNdviDto
import ke.co.baharilink.baharimrv.data.remote.ActivityNdviReadingDto
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.ui.components.Disclosure
import ke.co.baharilink.baharimrv.ui.components.GroupHeading
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.SheetDefRow
import ke.co.baharilink.baharimrv.ui.components.hairlineTop
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

private val pendingNdviStates = setOf("waiting", "queued", "running")

data class ActivityNdviUiState(
    val data: ActivityNdviDto? = null,
    val loading: Boolean = false,
    val recapturing: Boolean = false,
    val error: UiText? = null,
    val revision: Int = 0,
)

@HiltViewModel
class ActivityNdviViewModel @Inject constructor(private val repository: ProjectRepository) : ViewModel() {
    private val _state = MutableStateFlow(ActivityNdviUiState())
    val state = _state.asStateFlow()

    suspend fun observe(activityId: String) {
        try {
            do {
                _state.update { it.copy(loading = true, error = null) }
                val data = repository.activityNdvi(activityId)
                _state.update { it.copy(data = data, loading = false) }
                if (data.status !in pendingNdviStates) return
                delay(15_000)
            } while (true)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, error = e.readableMessageText()) }
        } finally { _state.update { it.copy(loading = false) } }
    }

    fun checkStatus() { _state.update { it.copy(revision = it.revision + 1) } }

    fun recapture(activityId: String) {
        if (_state.value.recapturing || _state.value.data?.status in pendingNdviStates) return
        _state.update { it.copy(recapturing = true, error = null) }
        viewModelScope.launch {
            try {
                val data = repository.recaptureActivityNdvi(activityId)
                _state.update { it.copy(data = data, recapturing = false, revision = it.revision + 1) }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                _state.update { it.copy(recapturing = false, error = e.readableMessageText()) }
            }
        }
    }
}

@Composable
fun ActivityNdviSection(activityId: String?, canRecapture: Boolean = false) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GroupHeading(stringResource(R.string.ndvi_heading_baseline))
        if (activityId == null) {
            GroupSheet {
                Text(
                    stringResource(R.string.ndvi_note_autocaptured),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.sheetRow(divider = false),
                )
                Text(
                    stringResource(R.string.ndvi_note_search_window),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.sheetRow(),
                )
            }
            return@Column
        }
        Text(
            stringResource(R.string.ndvi_note_vegetation),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val viewModel: ActivityNdviViewModel = hiltViewModel(key = "ndvi-$activityId")
        val state by viewModel.state.collectAsStateWithLifecycle()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(activityId, lifecycle, state.revision) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.observe(activityId) }
        }
        val data = state.data
        if (state.loading && data == null) {
            GroupSheet {
                Text(
                    stringResource(R.string.ndvi_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.sheetRow(divider = false),
                )
            }
        }
        data?.let { ndvi ->
            GroupSheet {
                SheetDefRow(
                    label = stringResource(R.string.plant_label_status),
                    value = ndviStatusText(ndvi.status),
                    divider = false,
                    valueColor = ndviStatusColor(ndvi.status),
                )
                if (ndvi.status in pendingNdviStates) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                        color = MaterialTheme.colorScheme.tertiary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                }
                if (ndvi.status == "waiting") {
                    NdviNote(stringResource(R.string.ndvi_note_waiting_slot))
                }
                if (ndvi.windowStart != null && ndvi.windowEnd != null) {
                    SheetDefRow(
                        stringResource(R.string.ndvi_label_search_window),
                        stringResource(R.string.ndvi_value_window_range, ndvi.windowStart.take(10), ndvi.windowEnd.take(10)),
                    )
                }
                if (ndvi.status == "no_observation") {
                    NdviNote(stringResource(R.string.ndvi_note_no_observation))
                }
                ndvi.error?.let { error ->
                    NdviNote(error, color = MaterialTheme.colorScheme.error)
                }
                ndvi.observation?.let { reading -> NdviReading(stringResource(R.string.ndvi_reading_planting_capture), reading) }
                ndvi.baseline?.takeIf { baseline -> baseline.id != ndvi.observation?.id }
                    ?.let { baseline -> NdviReading(stringResource(R.string.ndvi_reading_reference_baseline), baseline) }
                ndvi.latestPass?.let { pass ->
                    if (pass.id != ndvi.observation?.id && pass.id != ndvi.baseline?.id) {
                        NdviReading(stringResource(R.string.ndvi_reading_latest_pass), pass)
                    }
                    SheetDefRow(
                        stringResource(R.string.satellite_change_title),
                        ndvi.changeAbs?.let { String.format(Locale.US, "%+.4f", it) }
                            ?: stringResource(R.string.ndvi_value_not_available),
                    )
                    SheetDefRow(
                        stringResource(R.string.ndvi_label_relative_change),
                        ndvi.changePct?.let { String.format(Locale.US, "%+.2f%%", it) }
                            ?: stringResource(R.string.ndvi_value_not_available),
                    )
                }
                if (ndvi.latestPass == null && ndvi.observation != null) {
                    NdviNote(stringResource(R.string.ndvi_note_no_later_pass))
                }
            }
            Text(
                stringResource(R.string.ndvi_note_reports_update),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.error?.let { Text(it.resolve(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = viewModel::checkStatus, enabled = !state.loading && !state.recapturing) {
                Text(stringResource(R.string.ndvi_action_check_status))
            }
            if (canRecapture) {
                TextButton(
                    onClick = { viewModel.recapture(activityId) },
                    enabled = !state.loading && !state.recapturing && data?.status !in pendingNdviStates,
                ) { Text(if (state.recapturing) stringResource(R.string.ndvi_action_requesting) else stringResource(R.string.ndvi_action_recapture)) }
            }
        }
    }
}

@Composable
private fun NdviNote(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        modifier = Modifier
            .fillMaxWidth()
            .hairlineTop(MaterialTheme.colorScheme.outlineVariant, inset = 14.dp)
            .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp),
    )
}

/** Pending and failed captures never borrow the colour of a completed one. */
@Composable
private fun ndviStatusColor(status: String): Color = when (status) {
    "complete" -> MaterialTheme.colorScheme.primary
    "partial", "cloudy", "waiting", "queued", "running", "synthetic", "no_observation" -> MaterialTheme.colorScheme.tertiary
    "failed" -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurface
}

@Composable
private fun NdviReading(title: String, reading: ActivityNdviReadingDto) {
    SheetDefRow(
        label = title,
        value = if (reading.adapterMode == "sandbox") {
            stringResource(R.string.ndvi_value_sandbox)
        } else {
            listOfNotNull(reading.adapterMode, reading.quality.takeIf { it.isNotBlank() })
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { stringResource(R.string.ndvi_value_adapter_unavailable) }
        },
    )
    SheetDefRow(
        stringResource(R.string.satellite_change_mean_ndvi),
        reading.meanNdvi?.let { String.format(Locale.US, "%.4f", it) } ?: stringResource(R.string.plant_value_not_measured),
        muted = reading.meanNdvi == null,
    )
    SheetDefRow(
        stringResource(R.string.ndvi_label_scene_date),
        reading.acquiredAt?.take(10) ?: stringResource(R.string.ndvi_value_no_acquisition),
        muted = reading.acquiredAt.isNullOrBlank(),
    )
    SheetDefRow(
        stringResource(R.string.ndvi_label_cloud_cover),
        reading.cloudPct?.let { String.format(Locale.US, "%.1f%%", it) } ?: stringResource(R.string.plant_value_not_measured),
        muted = reading.cloudPct == null,
    )
    SheetDefRow(
        stringResource(R.string.ndvi_label_usable_coverage),
        reading.coveragePct?.let { String.format(Locale.US, "%.1f%%", it) } ?: stringResource(R.string.plant_value_not_measured),
        muted = reading.coveragePct == null,
    )
    if (reading.quality == "partial") {
        NdviNote(stringResource(R.string.ndvi_note_limited_pixels))
    }
    Disclosure(
        title = stringResource(R.string.ndvi_label_provenance),
        subtitle = stringResource(R.string.ndvi_sub_provenance),
        bordered = false,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 12.dp),
    ) {
        reading.sceneId?.let { SheetDefRow(stringResource(R.string.ndvi_label_scene), it, divider = false, monospace = true) }
        SheetDefRow(stringResource(R.string.ndvi_label_provider), reading.provider, divider = reading.sceneId == null)
        SheetDefRow(stringResource(R.string.ndvi_label_processing), reading.processingVersion)
        SheetDefRow(stringResource(R.string.ndvi_label_result_sha), reading.resultHash, monospace = true)
        reading.sourceActivityId?.let { SheetDefRow(stringResource(R.string.ndvi_label_source_activity), it, monospace = true) }
    }
}

@Composable
private fun ndviStatusText(status: String): String = when (status) {
    "waiting" -> stringResource(R.string.ndvi_status_waiting)
    "queued" -> stringResource(R.string.ndvi_status_queued)
    "running" -> stringResource(R.string.ndvi_status_running)
    "complete" -> stringResource(R.string.ndvi_status_complete)
    "partial" -> stringResource(R.string.ndvi_status_partial)
    "cloudy" -> stringResource(R.string.ndvi_status_cloudy)
    "synthetic" -> stringResource(R.string.ndvi_status_synthetic)
    "no_observation" -> stringResource(R.string.ndvi_status_no_observation)
    "failed" -> stringResource(R.string.ndvi_status_failed)
    "not_requested" -> stringResource(R.string.ndvi_status_not_requested)
    else -> status
}
