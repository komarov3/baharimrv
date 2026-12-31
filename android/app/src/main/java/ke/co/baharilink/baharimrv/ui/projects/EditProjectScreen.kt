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
import ke.co.baharilink.baharimrv.data.remote.UpdateProjectRequest
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.domain.ringVertices
import ke.co.baharilink.baharimrv.domain.boundaryPolygon
import ke.co.baharilink.baharimrv.domain.closeRing
import ke.co.baharilink.baharimrv.domain.isValidBoundary
import ke.co.baharilink.baharimrv.domain.ringAreaHectares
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

data class EditProjectUiState(
    val dashboard: LoadState<DashboardDto> = LoadState.Loading,
    val saving: Boolean = false,
    val error: UiText? = null,
    val saved: Boolean = false,
)

@HiltViewModel
class EditProjectViewModel @Inject constructor(
    private val repository: ProjectRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(EditProjectUiState())
    val state = _state.asStateFlow()

    fun load(projectId: String) {
        viewModelScope.launch {
            _state.update { it.copy(dashboard = LoadState.Loading) }
            try {
                _state.update { it.copy(dashboard = LoadState.Success(repository.dashboard(projectId))) }
            } catch (error: Exception) {
                _state.update { it.copy(dashboard = LoadState.Error(error.readableMessageText())) }
            }
        }
    }

    fun save(projectId: String, request: UpdateProjectRequest) {
        viewModelScope.launch {
            _state.update { it.copy(saving = true, error = null, saved = false) }
            try {
                repository.updateProject(projectId, request)
                _state.update { it.copy(saving = false, saved = true) }
            } catch (error: Exception) {
                _state.update { it.copy(saving = false, error = error.readableMessageText()) }
            }
        }
    }
}

@Composable
fun EditProjectScreen(
    projectId: String,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    viewModel: EditProjectViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf<String?>(null) }
    var communityGroup by remember { mutableStateOf<String?>(null) }
    var county by remember { mutableStateOf<String?>(null) }
    var region by remember { mutableStateOf<String?>(null) }
    var species by remember { mutableStateOf<String?>(null) }
    var conservationType by remember { mutableStateOf<String?>(null) }
    var shareBps by remember { mutableStateOf<String?>(null) }
    val vertices = remember { mutableStateListOf<Pair<Double, Double>>() }
    var message by remember { mutableStateOf<UiText?>(null) }

    LaunchedEffect(projectId) { viewModel.load(projectId) }
    LaunchedEffect(state.saved) {
        if (state.saved) onSaved()
    }

    val project = ((state.dashboard as? LoadState.Success<*>)?.data as? DashboardDto)?.project
    val ring = remember(vertices.toList()) { closeRing(vertices.toList()) }
    val surveyed = vertices.size >= 3 && isValidBoundary(ring)

    // Same sentences, same rule, each one now printed under the field it indicts.
    val nameMessage = message.takeIf { it == UiText(R.string.proj_err_project_name_required) }
    val shareMessage =
        message.takeIf { it == UiText(R.string.proj_err_share_bps) }

    Column(modifier = Modifier.fillMaxSize()) {
        BahariAppBar(title = stringResource(R.string.proj_action_edit_project), subtitle = project?.name ?: projectId, onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val d = state.dashboard) {
                is LoadState.Loading -> {
                    LoadingState(stringResource(R.string.proj_loading_project))
                }
                is LoadState.Error -> {
                    ErrorState(d.text) { viewModel.load(projectId) }
                }
                is LoadState.Success<*> -> {
                    val loaded = d.data as DashboardDto
                    if (name == null) {
                        name = loaded.project.name
                        communityGroup = loaded.project.communityGroup ?: ""
                        county = loaded.project.county ?: ""
                        region = loaded.project.region ?: ""
                        species = loaded.project.species ?: ""
                        conservationType = loaded.project.conservationType ?: ""
                        shareBps = (loaded.project.communityShareBasisPoints ?: 0).toString()
                        vertices.addAll(ringVertices(loaded.project.boundary))
                    }

                    if (loaded.project.status == "archived") {
                        Text(
                            stringResource(R.string.proj_edit_archived_notice),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        GroupHeading(stringResource(R.string.proj_group_basics))
                        Text(
                            stringResource(R.string.proj_methodology_locked_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = name ?: "",
                            onValueChange = { name = it },
                            label = { Text(stringResource(R.string.proj_field_project_name)) },
                            singleLine = true,
                            isError = nameMessage != null,
                            supportingText = { nameMessage?.let { Text(it.resolve()) } },
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(value = communityGroup ?: "", onValueChange = { communityGroup = it }, label = { Text(stringResource(R.string.proj_field_community_group)) }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedTextField(value = county ?: "", onValueChange = { county = it }, label = { Text(stringResource(R.string.proj_field_county)) }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = region ?: "", onValueChange = { region = it }, label = { Text(stringResource(R.string.proj_field_region_country)) }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.weight(1f))
                        }
                        OutlinedTextField(value = species ?: "", onValueChange = { species = it }, label = { Text(stringResource(R.string.proj_field_species)) }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedTextField(value = conservationType ?: "", onValueChange = { conservationType = it }, label = { Text(stringResource(R.string.proj_field_conservation_type)) }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.weight(1f))
                            OutlinedTextField(
                                value = shareBps ?: "",
                                onValueChange = { shareBps = it },
                                label = { Text(stringResource(R.string.proj_field_community_share_bps)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                isError = shareMessage != null,
                                supportingText = { shareMessage?.let { Text(it.resolve()) } },
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        GroupHeading(stringResource(R.string.proj_group_project_outline))
                        Text(
                            if (loaded.project.boundary != null)
                                stringResource(R.string.proj_edit_project_outline_existing)
                            else
                                stringResource(R.string.proj_edit_project_outline_optional),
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
                                    R.string.proj_outline_set_ha,
                                    String.format(Locale.US, "%.2f", ringAreaHectares(ring)),
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else if (vertices.isNotEmpty()) {
                            Text(
                                stringResource(R.string.proj_drop_three_corners),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!surveyed && loaded.project.boundary != null && vertices.isEmpty()) {
                            Text(
                                stringResource(R.string.proj_clearing_keeps_project_outline),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }

                    state.error?.let {
                        Text(it.resolve(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        if (project != null) {
            StickyFooter {
                BahariButton(
                    onClick = {
                        message = null
                        val currentName = name?.trim().orEmpty()
                        if (currentName.isEmpty()) {
                            message = UiText(R.string.proj_err_project_name_required)
                            return@BahariButton
                        }
                        val share = shareBps?.trim()?.toIntOrNull()
                        if (shareBps?.isNotBlank() == true && share == null) {
                            message = UiText(R.string.proj_err_share_bps)
                            return@BahariButton
                        }
                        viewModel.save(
                            projectId,
                            UpdateProjectRequest(
                                name = currentName,
                                communityGroup = communityGroup?.trim(),
                                county = county?.trim(),
                                region = region?.trim(),
                                species = species?.trim(),
                                conservationType = conservationType?.trim(),
                                communityShareBasisPoints = share,
                                boundary = if (surveyed) boundaryPolygon(ring) else null,
                            ),
                        )
                    },
                    variant = BahariButtonVariant.GREEN,
                    enabled = !state.saving && project.status != "archived",
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (state.saving) stringResource(R.string.plant_saving) else stringResource(R.string.proj_action_save_changes)) }
                BahariButton(onClick = onBack, variant = BahariButtonVariant.OUTLINED, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.common_back)) }
            }
        }
    }
}
