package ke.co.baharilink.baharimrv.ui.projects

import androidx.compose.foundation.clickable
import ke.co.baharilink.baharimrv.ui.resolve
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.ProjectRowDto
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_AREA
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_COMMUNITY_GROUP
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_COMMUNITY_SHARE
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_CONSERVATION_TYPE
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_LATITUDE
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_LONGITUDE
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_METHODOLOGY
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_NAME
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_PLOT_CODE
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_PLOT_SITE
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_SITES
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_SPECIES
import ke.co.baharilink.baharimrv.domain.validateProjectForm
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.SkeletonCard
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.stateTone
import ke.co.baharilink.baharimrv.ui.components.GroupSheet

@Composable
fun ProjectsScreen(
    onProjectClick: (String) -> Unit,
    viewModel: ProjectsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showCreate by rememberSaveable { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        // The create toggle is the destination's only header action. It used to be a section
        // header inside the list, so it scrolled away above the first project card.
        BahariAppBar(
            title = stringResource(R.string.onboarding_step_project_eyebrow),
            actions = {
                if (state.canCreateProjects) {
                    TextButton(onClick = { showCreate = !showCreate }, modifier = Modifier.height(48.dp)) {
                        Text(if (showCreate) stringResource(R.string.market_action_cancel) else stringResource(R.string.proj_action_create_project))
                    }
                }
            },
        )

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (showCreate) {
                item { CreateProjectForm(state = state, viewModel = viewModel, onDone = { showCreate = false }) }
            }

            state.createdProjectId?.let { id ->
                item {
                    Text(stringResource(R.string.proj_msg_project_created, id), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
            state.createError?.let { message ->
                item { Text(message.resolve(), color = MaterialTheme.colorScheme.error) }
            }

            item {
                when (val projects = state.projects) {
                    is LoadState.Loading -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        repeat(2) { SkeletonCard() }
                    }
                    is LoadState.Error -> ErrorState(projects.text, onRetry = viewModel::load)
                    is LoadState.Success -> {
                        if (projects.data.isEmpty()) {
                            EmptyState(stringResource(R.string.proj_empty_no_projects_title), stringResource(R.string.proj_empty_no_projects_body))
                        }
                    }
                }
            }

            val projects = (state.projects as? LoadState.Success)?.data ?: emptyList()
            if (projects.isNotEmpty()) {
                // One bordered sheet of hairline rows instead of a stack of identical cards.
                // The three lines and the em dash for each absent value are unchanged.
                item {
                    GroupSheet {
                        projects.forEachIndexed { index, project ->
                            ProjectListRow(
                                project = project,
                                divider = index > 0,
                                onClick = { onProjectClick(project.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectListRow(project: ProjectRowDto, divider: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .sheetRow(divider)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(project.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            StatusChip(project.status, tone = stateTone(project.status))
        }
        Text(stringResource(R.string.proj_row_site, project.site ?: "—"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.proj_row_species, project.species ?: "—"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.proj_row_manager, project.managerName ?: "—"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun CreateProjectForm(
    state: ProjectsUiState,
    viewModel: ProjectsViewModel,
    onDone: () -> Unit,
) {
    val form = state.createForm
    val methodologyIds = if (state.methodologiesLoaded) state.methodologies.map { it.id } else null
    val errors = validateProjectForm(form, methodologyIds)

    fun shouldShowError(field: String): Boolean =
        field in state.createTouchedFields || state.createSubmitAttempted

    @Composable
    fun fieldError(field: String): String? =
        if (shouldShowError(field)) errors[field]?.resolve() else null

    fun Modifier.trackFieldTouch(field: String): Modifier = composed {
        var gainedFocus by rememberSaveable { mutableStateOf(false) }
        onFocusChanged { focusState ->
            if (focusState.isFocused) {
                gainedFocus = true
            } else if (gainedFocus) {
                viewModel.markCreateFieldTouched(field)
            }
        }
    }

    // The form is flat: fourteen fields inside one card pushed the whole list off the
    // screen, and the card carried no information the section headings do not.
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = form.name,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(name = value) } },
            label = { Text(stringResource(R.string.proj_field_project_name)) },
            isError = fieldError(PROJECT_FIELD_NAME) != null,
            supportingText = { fieldError(PROJECT_FIELD_NAME)?.let { Text(it) } },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_NAME),
        )
        OutlinedTextField(
            value = form.communityGroup,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(communityGroup = value) } },
            label = { Text(stringResource(R.string.proj_field_community_group)) },
            isError = fieldError(PROJECT_FIELD_COMMUNITY_GROUP) != null,
            supportingText = { fieldError(PROJECT_FIELD_COMMUNITY_GROUP)?.let { Text(it) } },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_COMMUNITY_GROUP),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = form.county,
                onValueChange = { value -> viewModel.updateCreateForm { it.copy(county = value) } },
                label = { Text(stringResource(R.string.auth_field_county)) },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = form.region,
                onValueChange = { value -> viewModel.updateCreateForm { it.copy(region = value) } },
                label = { Text(stringResource(R.string.auth_field_region)) },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            var conservationExpanded by remember { mutableStateOf(false) }
            val conservationOptions = listOf("mangrove", "seagrass", "reef")
            ExposedDropdownMenuBox(
                expanded = conservationExpanded,
                onExpandedChange = { conservationExpanded = !conservationExpanded },
                modifier = Modifier.weight(1f),
            ) {
                OutlinedTextField(
                    value = form.conservationType,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.proj_field_conservation_type_label)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = conservationExpanded) },
                    modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable, true).fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                )
                ExposedDropdownMenu(expanded = conservationExpanded, onDismissRequest = { conservationExpanded = false }) {
                    conservationOptions.forEach { option ->
                        DropdownMenuItem(text = { Text(option) }, onClick = {
                            viewModel.setCreateConservationType(option)
                            viewModel.markCreateFieldTouched(PROJECT_FIELD_CONSERVATION_TYPE)
                            conservationExpanded = false
                        })
                    }
                }
            }
            val speciesOptions = when (form.conservationType) {
                "seagrass" -> listOf("Thalassia hemprichii", "Cymodocea rotundata", "Enhalus acoroides", "Halodule uninervis")
                "reef" -> listOf("Acropora spp.", "Porites spp.", "Pocillopora spp.", "Mixed hard coral")
                else -> listOf("Rhizophora mucronata", "Avicennia marina", "Sonneratia alba", "Bruguiera gymnorrhiza")
            }
            var speciesExpanded by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(
                expanded = speciesExpanded,
                onExpandedChange = { speciesExpanded = !speciesExpanded },
                modifier = Modifier.weight(1f),
            ) {
                OutlinedTextField(
                    value = form.species,
                    onValueChange = { value -> viewModel.updateCreateForm { it.copy(species = value) } },
                    label = { Text(stringResource(R.string.proj_field_species)) },
                    isError = fieldError(PROJECT_FIELD_SPECIES) != null,
                    supportingText = { fieldError(PROJECT_FIELD_SPECIES)?.let { Text(it) } },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = speciesExpanded) },
                    modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryEditable, true).fillMaxWidth().trackFieldTouch(PROJECT_FIELD_SPECIES),
                    shape = MaterialTheme.shapes.small,
                )
                ExposedDropdownMenu(expanded = speciesExpanded, onDismissRequest = { speciesExpanded = false }) {
                    speciesOptions.forEach { option ->
                        DropdownMenuItem(text = { Text(option) }, onClick = {
                            viewModel.updateCreateForm { it.copy(species = option) }
                            viewModel.markCreateFieldTouched(PROJECT_FIELD_SPECIES)
                            speciesExpanded = false
                        })
                    }
                }
            }
        }
        OutlinedTextField(
            value = form.communityShareBasisPoints,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(communityShareBasisPoints = value) } },
            label = { Text(stringResource(R.string.proj_field_community_share_bps)) },
            supportingText = {
                val message = fieldError(PROJECT_FIELD_COMMUNITY_SHARE)
                if (message != null) Text(message) else Text(stringResource(R.string.proj_hint_share_bps))
            },
            isError = fieldError(PROJECT_FIELD_COMMUNITY_SHARE) != null,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_COMMUNITY_SHARE),
        )
        OutlinedTextField(
            value = form.sites,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(sites = value) } },
            label = { Text(stringResource(R.string.proj_field_sites_comma)) },
            placeholder = { Text(stringResource(R.string.proj_ph_sites)) },
            isError = fieldError(PROJECT_FIELD_SITES) != null,
            supportingText = { fieldError(PROJECT_FIELD_SITES)?.let { Text(it) } },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_SITES),
        )
        var methodologyExpanded by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(
            expanded = methodologyExpanded,
            onExpandedChange = { methodologyExpanded = !methodologyExpanded },
        ) {
            OutlinedTextField(
                value = state.methodologies.firstOrNull { it.id == form.methodologyId }?.let { "${it.name} (${it.version})" } ?: form.methodologyId,
                onValueChange = {},
                readOnly = true,
                label = { Text(stringResource(R.string.home_provenance_methodology)) },
                isError = fieldError(PROJECT_FIELD_METHODOLOGY) != null,
                supportingText = {
                    val message = fieldError(PROJECT_FIELD_METHODOLOGY)
                        ?: if (!state.methodologiesLoaded) stringResource(R.string.proj_loading_methodologies) else null
                    message?.let { Text(it) }
                },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = methodologyExpanded) },
                modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable, true).fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
            )
            ExposedDropdownMenu(expanded = methodologyExpanded, onDismissRequest = { methodologyExpanded = false }) {
                state.methodologies.forEach { methodology ->
                    DropdownMenuItem(text = { Text("${methodology.name} ${methodology.version}") }, onClick = {
                        viewModel.updateCreateForm { it.copy(methodologyId = methodology.id) }
                        viewModel.markCreateFieldTouched(PROJECT_FIELD_METHODOLOGY)
                        methodologyExpanded = false
                    })
                }
            }
        }
        if (!state.methodologiesLoaded || state.methodologies.isEmpty()) {
            TextButton(onClick = viewModel::loadMethodologies) { Text(stringResource(R.string.proj_action_reload_methodologies)) }
        }
        OutlinedTextField(
            value = form.plotCode,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(plotCode = value) } },
            label = { Text(stringResource(R.string.proj_field_first_plot_code)) },
            placeholder = { Text(stringResource(R.string.proj_ph_plot_code)) },
            isError = fieldError(PROJECT_FIELD_PLOT_CODE) != null,
            supportingText = { fieldError(PROJECT_FIELD_PLOT_CODE)?.let { Text(it) } },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_PLOT_CODE),
        )
        OutlinedTextField(
            value = form.plotSite,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(plotSite = value) } },
            label = { Text(stringResource(R.string.proj_field_first_plot_site)) },
            placeholder = { Text(stringResource(R.string.proj_ph_plot_site)) },
            isError = fieldError(PROJECT_FIELD_PLOT_SITE) != null,
            supportingText = { fieldError(PROJECT_FIELD_PLOT_SITE)?.let { Text(it) } },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_PLOT_SITE),
        )
        OutlinedTextField(
            value = form.areaHectares,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(areaHectares = value) } },
            label = { Text(stringResource(R.string.proj_field_area_ha)) },
            placeholder = { Text(stringResource(R.string.proj_ph_area)) },
            isError = fieldError(PROJECT_FIELD_AREA) != null,
            supportingText = { fieldError(PROJECT_FIELD_AREA)?.let { Text(it) } },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_AREA),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = form.latitude,
                onValueChange = { value -> viewModel.updateCreateForm { it.copy(latitude = value) } },
                label = { Text(stringResource(R.string.mon_field_latitude)) },
                placeholder = { Text(stringResource(R.string.proj_ph_latitude)) },
                isError = fieldError(PROJECT_FIELD_LATITUDE) != null,
                supportingText = { fieldError(PROJECT_FIELD_LATITUDE)?.let { Text(it) } },
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.weight(1f).trackFieldTouch(PROJECT_FIELD_LATITUDE),
            )
            OutlinedTextField(
                value = form.longitude,
                onValueChange = { value -> viewModel.updateCreateForm { it.copy(longitude = value) } },
                label = { Text(stringResource(R.string.proj_field_longitude)) },
                placeholder = { Text(stringResource(R.string.proj_ph_longitude)) },
                isError = fieldError(PROJECT_FIELD_LONGITUDE) != null,
                supportingText = { fieldError(PROJECT_FIELD_LONGITUDE)?.let { Text(it) } },
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.weight(1f).trackFieldTouch(PROJECT_FIELD_LONGITUDE),
            )
        }

        val formValid = state.methodologiesLoaded && errors.isEmpty()
        Button(
            onClick = viewModel::createProject,
            enabled = !state.creating && formValid,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            if (state.creating) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                Text(stringResource(R.string.proj_msg_creating), modifier = Modifier.padding(start = 8.dp))
            } else {
                Text(stringResource(R.string.proj_action_create_project))
            }
        }
        if (state.createdProjectId != null) {
            TextButton(onClick = onDone) { Text(stringResource(R.string.mon_action_done)) }
        }
    }
}
