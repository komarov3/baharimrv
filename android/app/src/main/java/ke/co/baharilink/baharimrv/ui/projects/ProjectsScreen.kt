package ke.co.baharilink.baharimrv.ui.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import ke.co.baharilink.baharimrv.ui.components.BahariCard
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.LedgerCard
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.SectionHeader
import ke.co.baharilink.baharimrv.ui.components.SkeletonCard
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.stateTone

@Composable
fun ProjectsScreen(
    onProjectClick: (String) -> Unit,
    viewModel: ProjectsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showCreate by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionHeader(title = "Projects", action = {
                TextButton(onClick = { showCreate = !showCreate }) {
                    Text(if (showCreate) "Cancel" else "Create project")
                }
            })
        }

        if (showCreate) {
            item { CreateProjectForm(state = state, viewModel = viewModel, onDone = { showCreate = false }) }
        }

        state.createdProjectId?.let { id ->
            item {
                Text("Project created: $id", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
        state.createError?.let { message ->
            item { Text(message, color = MaterialTheme.colorScheme.error) }
        }

        item {
            when (val projects = state.projects) {
                is LoadState.Loading -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(2) { SkeletonCard() }
                }
                is LoadState.Error -> ErrorState(projects.message, onRetry = viewModel::load)
                is LoadState.Success -> {
                    if (projects.data.isEmpty()) {
                        EmptyState("No projects yet", "Create your first conservation project to begin monitoring.")
                    }
                }
            }
        }

        val projects = (state.projects as? LoadState.Success)?.data ?: emptyList()
        items(projects) { project ->
            BahariCard(onClick = { onProjectClick(project.id) }) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(project.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    StatusChip(project.status, tone = stateTone(project.status))
                }
                Text("Site: ${project.site ?: "—"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Species: ${project.species ?: "—"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Manager: ${project.managerName ?: "—"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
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

    fun fieldError(field: String): String? =
        if (shouldShowError(field)) errors[field] else null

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

    LedgerCard {
        OutlinedTextField(
            value = form.name,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(name = value) } },
            label = { Text("Project name") },
            isError = fieldError(PROJECT_FIELD_NAME) != null,
            supportingText = { fieldError(PROJECT_FIELD_NAME)?.let { Text(it) } },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_NAME),
        )
        OutlinedTextField(
            value = form.communityGroup,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(communityGroup = value) } },
            label = { Text("Community group") },
            isError = fieldError(PROJECT_FIELD_COMMUNITY_GROUP) != null,
            supportingText = { fieldError(PROJECT_FIELD_COMMUNITY_GROUP)?.let { Text(it) } },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_COMMUNITY_GROUP),
        )
        OutlinedTextField(
            value = form.county,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(county = value) } },
            label = { Text("County (optional)") },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = form.region,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(region = value) } },
            label = { Text("Region / country (optional)") },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        var conservationExpanded by remember { mutableStateOf(false) }
        val conservationOptions = listOf("mangrove", "seagrass", "reef")
        ExposedDropdownMenuBox(
            expanded = conservationExpanded,
            onExpandedChange = { conservationExpanded = !conservationExpanded },
        ) {
            OutlinedTextField(
                value = form.conservationType,
                onValueChange = {},
                readOnly = true,
                label = { Text("Type of conservation") },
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
        ) {
            OutlinedTextField(
                value = form.species,
                onValueChange = { value -> viewModel.updateCreateForm { it.copy(species = value) } },
                label = { Text("Species") },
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
        OutlinedTextField(
            value = form.communityShareBasisPoints,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(communityShareBasisPoints = value) } },
            label = { Text("Community share (basis points)") },
            supportingText = {
                val message = fieldError(PROJECT_FIELD_COMMUNITY_SHARE)
                if (message != null) Text(message) else Text("0 to 10000 basis points; listings require a share above 0%.")
            },
            isError = fieldError(PROJECT_FIELD_COMMUNITY_SHARE) != null,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_COMMUNITY_SHARE),
        )
        OutlinedTextField(
            value = form.sites,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(sites = value) } },
            label = { Text("Sites (comma separated)") },
            placeholder = { Text("e.g. Mikoko Park, Mtwapa Creek") },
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
                label = { Text("Methodology") },
                isError = fieldError(PROJECT_FIELD_METHODOLOGY) != null,
                supportingText = {
                    val message = fieldError(PROJECT_FIELD_METHODOLOGY)
                        ?: if (!state.methodologiesLoaded) "Loading methodologies from the server…" else null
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
            TextButton(onClick = viewModel::loadMethodologies) { Text("Reload methodologies") }
        }
        OutlinedTextField(
            value = form.plotCode,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(plotCode = value) } },
            label = { Text("First plot code") },
            placeholder = { Text("e.g. P1") },
            isError = fieldError(PROJECT_FIELD_PLOT_CODE) != null,
            supportingText = { fieldError(PROJECT_FIELD_PLOT_CODE)?.let { Text(it) } },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_PLOT_CODE),
        )
        OutlinedTextField(
            value = form.plotSite,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(plotSite = value) } },
            label = { Text("First plot site name") },
            placeholder = { Text("Must match one of the sites listed above") },
            isError = fieldError(PROJECT_FIELD_PLOT_SITE) != null,
            supportingText = { fieldError(PROJECT_FIELD_PLOT_SITE)?.let { Text(it) } },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_PLOT_SITE),
        )
        OutlinedTextField(
            value = form.areaHectares,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(areaHectares = value) } },
            label = { Text("Area (ha)") },
            placeholder = { Text("e.g. 2.5") },
            isError = fieldError(PROJECT_FIELD_AREA) != null,
            supportingText = { fieldError(PROJECT_FIELD_AREA)?.let { Text(it) } },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_AREA),
        )
        OutlinedTextField(
            value = form.latitude,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(latitude = value) } },
            label = { Text("Latitude") },
            placeholder = { Text("e.g. -4.0532") },
            isError = fieldError(PROJECT_FIELD_LATITUDE) != null,
            supportingText = { fieldError(PROJECT_FIELD_LATITUDE)?.let { Text(it) } },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_LATITUDE),
        )
        OutlinedTextField(
            value = form.longitude,
            onValueChange = { value -> viewModel.updateCreateForm { it.copy(longitude = value) } },
            label = { Text("Longitude") },
            placeholder = { Text("e.g. 39.6741") },
            isError = fieldError(PROJECT_FIELD_LONGITUDE) != null,
            supportingText = { fieldError(PROJECT_FIELD_LONGITUDE)?.let { Text(it) } },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().trackFieldTouch(PROJECT_FIELD_LONGITUDE),
        )

        val formValid = state.methodologiesLoaded && errors.isEmpty()
        Button(
            onClick = viewModel::createProject,
            enabled = !state.creating && formValid,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            if (state.creating) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                Text("Creating…", modifier = Modifier.padding(start = 8.dp))
            } else {
                Text("Create project")
            }
        }
        if (state.createdProjectId != null) {
            TextButton(onClick = onDone) { Text("Done") }
        }
    }
}
