package ke.co.baharilink.baharimrv.ui.projects

import androidx.compose.foundation.layout.Arrangement
import ke.co.baharilink.baharimrv.ui.resolve
import ke.co.baharilink.baharimrv.ui.components.readableMessageText
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import java.util.Locale
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.DashboardDto
import ke.co.baharilink.baharimrv.data.remote.PlotDto
import ke.co.baharilink.baharimrv.data.remote.UpdatePlotRequest
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.domain.ringVertices
import ke.co.baharilink.baharimrv.domain.boundaryPolygon
import ke.co.baharilink.baharimrv.domain.closeRing
import ke.co.baharilink.baharimrv.domain.isValidBoundary
import ke.co.baharilink.baharimrv.domain.ringAreaHectares
import ke.co.baharilink.baharimrv.domain.ringCentroid
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.BahariButton
import ke.co.baharilink.baharimrv.ui.components.BahariButtonVariant
import ke.co.baharilink.baharimrv.ui.components.BoundaryCaptureMap
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.GroupHeading
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.LoadingState
import ke.co.baharilink.baharimrv.ui.components.StickyFooter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EditPlotUiState(
    val plot: LoadState<PlotDto> = LoadState.Loading,
    val saving: Boolean = false,
    val error: UiText? = null,
    val saved: Boolean = false,
)

@HiltViewModel
class EditPlotViewModel @Inject constructor(
    private val repository: ProjectRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(EditPlotUiState())
    val state = _state.asStateFlow()

    fun load(projectId: String, plotId: String) {
        viewModelScope.launch {
            _state.update { it.copy(plot = LoadState.Loading) }
            try {
                val dashboard = repository.dashboard(projectId)
                val plot = (dashboard as DashboardDto).plots.firstOrNull { it.id == plotId }
                _state.update {
                    if (plot == null) {
                        it.copy(plot = LoadState.Error(UiText(R.string.proj_err_plot_removed)))
                    } else {
                        it.copy(plot = LoadState.Success(plot))
                    }
                }
            } catch (error: Exception) {
                _state.update { it.copy(plot = LoadState.Error(error.readableMessageText())) }
            }
        }
    }

    fun save(projectId: String, plotId: String, request: UpdatePlotRequest) {
        viewModelScope.launch {
            _state.update { it.copy(saving = true, error = null, saved = false) }
            try {
                repository.updatePlot(projectId, plotId, request)
                _state.update { it.copy(saving = false, saved = true) }
            } catch (error: Exception) {
                _state.update { it.copy(saving = false, error = error.readableMessageText()) }
            }
        }
    }
}

@Composable
fun EditPlotScreen(
    projectId: String,
    plotId: String,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    viewModel: EditPlotViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var code by remember { mutableStateOf<String?>(null) }
    var area by remember { mutableStateOf<String?>(null) }
    var latitude by remember { mutableStateOf<String?>(null) }
    var longitude by remember { mutableStateOf<String?>(null) }
    val vertices = remember { mutableStateListOf<Pair<Double, Double>>() }
    var message by remember { mutableStateOf<UiText?>(null) }

    LaunchedEffect(plotId) { viewModel.load(projectId, plotId) }
    LaunchedEffect(state.saved) {
        if (state.saved) onSaved()
    }

    val plot = (state.plot as? LoadState.Success<*>)?.data as? PlotDto
    val ring = remember(vertices.toList()) { closeRing(vertices.toList()) }
    val surveyed = vertices.size >= 3 && isValidBoundary(ring)

    // Same sentences, same rule, each one now printed under the field it indicts.
    val codeMessage = message.takeIf { it == UiText(R.string.proj_err_plot_code_required) }
    val coordsMessage = message.takeIf { it == UiText(R.string.proj_err_coords_or_outline) }
    val areaMessage = message.takeIf { it == UiText(R.string.proj_err_area_hectares) }

    Column(modifier = Modifier.fillMaxSize()) {
        BahariAppBar(title = stringResource(R.string.proj_edit_plot_title), subtitle = projectId, onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val p = state.plot) {
                is LoadState.Loading -> LoadingState(stringResource(R.string.proj_loading_plot))
                is LoadState.Error -> ErrorState(p.text) { viewModel.load(projectId, plotId) }
                is LoadState.Success<*> -> {
                    val current = p.data as PlotDto
                    if (code == null) {
                        code = current.label
                        area = current.areaHectares ?: ""
                        latitude = current.latitude.toString()
                        longitude = current.longitude.toString()
                        vertices.addAll(ringVertices(current.boundary))
                    }

                    OutlinedTextField(
                        value = code ?: "",
                        onValueChange = { code = it },
                        label = { Text(stringResource(R.string.proj_field_plot_code)) },
                        singleLine = true,
                        isError = codeMessage != null,
                        supportingText = { codeMessage?.let { Text(it.resolve()) } },
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        GroupHeading(stringResource(R.string.proj_group_boundary))
                        Text(
                            if (current.boundary != null) stringResource(R.string.proj_edit_outline_existing)
                            else stringResource(R.string.proj_edit_outline_optional),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        BoundaryCaptureMap(
                            vertices = vertices,
                            tapEnabled = { true },
                            onVertex = { lon, lat -> vertices.add(lon to lat) },
                            modifier = Modifier.fillMaxWidth().height(260.dp),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BahariButton(onClick = { if (vertices.isNotEmpty()) vertices.removeAt(vertices.size - 1) }, variant = BahariButtonVariant.OUTLINED, small = true, enabled = vertices.isNotEmpty()) { Text(stringResource(R.string.proj_action_undo)) }
                            BahariButton(onClick = { vertices.clear() }, variant = BahariButtonVariant.GHOST, small = true, enabled = vertices.isNotEmpty()) { Text(stringResource(R.string.proj_action_clear)) }
                        }
                        if (surveyed) {
                            Text(
                                stringResource(
                                    R.string.proj_plot_surveyed_derived_ha,
                                    String.format(Locale.US, "%.2f", ringAreaHectares(ring)),
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else if (current.boundary != null && vertices.isEmpty()) {
                            Text(
                                stringResource(R.string.proj_edit_clearing_keeps_outline),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }

                    if (!surveyed || current.boundary == null) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            GroupHeading(stringResource(R.string.proj_group_position_area))
                            OutlinedTextField(
                                value = area ?: "",
                                onValueChange = { area = it },
                                label = { Text(stringResource(R.string.proj_field_area_ha)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                isError = areaMessage != null,
                                supportingText = { areaMessage?.let { Text(it.resolve()) } },
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlinedTextField(
                                    value = latitude ?: "",
                                    onValueChange = { latitude = it },
                                    label = { Text(stringResource(R.string.mon_field_latitude)) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    isError = coordsMessage != null,
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = longitude ?: "",
                                    onValueChange = { longitude = it },
                                    label = { Text(stringResource(R.string.proj_field_longitude)) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    isError = coordsMessage != null,
                                    supportingText = { coordsMessage?.let { Text(it.resolve()) } },
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }

                    state.error?.let {
                        Text(it.resolve(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        if (plot != null) {
            StickyFooter {
                BahariButton(
                    onClick = {
                        message = null
                        val currentCode = code?.trim().orEmpty()
                        if (currentCode.isEmpty()) {
                            message = UiText(R.string.proj_err_plot_code_required)
                            return@BahariButton
                        }
                        if (surveyed) {
                            val (lat, lon) = ringCentroid(ring)
                            viewModel.save(
                                projectId, plotId,
                                UpdatePlotRequest(
                                    code = currentCode,
                                    latitude = lat,
                                    longitude = lon,
                                    areaHectares = String.format(Locale.US, "%.6f", ringAreaHectares(ring)),
                                    boundary = boundaryPolygon(ring),
                                ),
                            )
                        } else {
                            val lat = latitude?.toDoubleOrNull()
                            val lon = longitude?.toDoubleOrNull()
                            val ha = area?.toDoubleOrNull()
                            if (lat == null || lon == null) {
                                message = UiText(R.string.proj_err_coords_or_outline)
                                return@BahariButton
                            }
                            if (plot.boundary == null && ha == null) {
                                message = UiText(R.string.proj_err_area_hectares)
                                return@BahariButton
                            }
                            viewModel.save(
                                projectId, plotId,
                                UpdatePlotRequest(
                                    code = currentCode,
                                    latitude = lat,
                                    longitude = lon,
                                    areaHectares = area?.trim()?.ifBlank { null } ?: plot.areaHectares,
                                ),
                            )
                        }
                    },
                    variant = BahariButtonVariant.GREEN,
                    enabled = !state.saving,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (state.saving) stringResource(R.string.plant_saving) else stringResource(R.string.proj_action_save_plot)) }
                BahariButton(onClick = onBack, variant = BahariButtonVariant.OUTLINED, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.common_back)) }
            }
        }
    }
}
