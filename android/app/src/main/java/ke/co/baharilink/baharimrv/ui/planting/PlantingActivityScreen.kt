package ke.co.baharilink.baharimrv.ui.planting

import android.content.ContentValues
import ke.co.baharilink.baharimrv.ui.UiText
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.*
import ke.co.baharilink.baharimrv.ui.resolve
import java.text.SimpleDateFormat
import java.util.*

// ── Species data ──────────────────────────────────────────────────────────────

data class MangroveSpecies(
    val scientificName: String,
    val commonName: String,
    val family: String,
    val typicalSurvivalRate: String,
    val growthRate: String,
)

val mangroveSpeciesList = listOf(
    MangroveSpecies("Rhizophora mucronata", "Red Mangrove",        "Rhizophoraceae", "70-85%", "Fast"),
    MangroveSpecies("Avicennia marina",     "Grey Mangrove",       "Avicenniaceae",  "65-80%", "Medium"),
    MangroveSpecies("Ceriops tagal",        "Yellow Mangrove",     "Rhizophoraceae", "60-75%", "Slow"),
    MangroveSpecies("Sonneratia alba",      "Mangrove Apple",      "Lythraceae",     "55-70%", "Fast"),
    MangroveSpecies("Bruguiera gymnorrhiza","Oriental Mangrove",   "Rhizophoraceae", "65-80%", "Medium"),
    MangroveSpecies("Xylocarpus granatum",  "Cannonball Mangrove", "Meliaceae",      "50-65%", "Slow"),
)

data class PendingPhoto(
    val uri: Uri,
    val fileName: String,
    val sizeBytes: Long,
    val uploadStatus: String = "Selected, not uploaded",
    val uploadedId: String? = null,
    val error: UiText? = null,
)

private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
private val tabularFigures = TextStyle(fontFeatureSettings = "tnum")
private const val PHOTO_UPLOADING = "Uploading…"

// ── Screen ────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlantingActivityScreen(
    viewModel: PlantingActivityViewModel = hiltViewModel(),
    onBack: () -> Unit,
    onOpenActivity: (String) -> Unit,
    projectId: String,
) {
    val state   by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    SessionAwareToast(state.message?.resolve())
    SessionAwareToast(state.error?.resolve())

    var speciesExpanded    by remember { mutableStateOf(false) }
    var showStartDatePicker by remember { mutableStateOf(false) }
    var showEndDatePicker   by remember { mutableStateOf(false) }
    var showPhotoMenu       by remember { mutableStateOf(false) }
    val pendingPhotos = state.photos
    val busy = state.creating || state.uploading
    val createdActivityId = state.createdActivityId
    val hasPendingPhotos = pendingPhotos.any { it.uploadedId == null }
    var leaveAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun requestLeave(action: () -> Unit) {
        if (busy || hasPendingPhotos) leaveAction = action else action()
    }
    BackHandler { requestLeave(onBack) }
    if (leaveAction != null) {
        AlertDialog(
            onDismissRequest = { leaveAction = null },
            title = { Text(if (busy) stringResource(R.string.plant_dialog_upload_in_progress) else stringResource(R.string.plant_dialog_photos_not_uploaded)) },
            text = { Text(if (busy) stringResource(R.string.plant_dialog_wait_uploads)
                else stringResource(R.string.plant_dialog_discard_photos)) },
            confirmButton = {
                TextButton(onClick = { leaveAction = null }) { Text(stringResource(R.string.plant_dialog_stay)) }
            },
            dismissButton = {
                if (!busy) TextButton(onClick = { val action = leaveAction; leaveAction = null; action?.invoke() }) { Text(stringResource(R.string.plant_dialog_leave_without)) }
            },
        )
    }

    // Team fields stay local; weather/tide/soil/notes live in the ViewModel for live autofill.
    var teamSize         by remember { mutableStateOf("") }
    var teamLead         by remember { mutableStateOf("") }
    var volunteers       by remember { mutableStateOf("") }
    val optionalFields = linkedMapOf(
        "weather" to stringResource(R.string.plant_opt_weather),
        "tide" to stringResource(R.string.plant_opt_tide),
        "soil" to stringResource(R.string.plant_opt_soil),
        "teamLead" to stringResource(R.string.plant_opt_team_lead),
        "teamSize" to stringResource(R.string.plant_opt_team_size),
        "volunteers" to stringResource(R.string.plant_opt_volunteers),
        "notes" to stringResource(R.string.plant_opt_notes),
    )
    val optionalValues = mapOf(
        "weather" to state.weatherCondition,
        "tide" to state.tideCondition,
        "soil" to state.soilCondition,
        "teamLead" to teamLead,
        "teamSize" to teamSize,
        "volunteers" to volunteers,
        "notes" to state.notes,
    )
    val optionalFilled = optionalValues.values.count { it.isNotBlank() }

    // Camera URI holder
    var cameraUri by remember { mutableStateOf<Uri?>(null) }

    // Helper: resolve display name + size from a URI
    fun resolvePhotoMeta(uri: Uri): PendingPhoto {
        val (name, size) = context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { c ->
                if (c.moveToFirst()) c.getString(0) to c.getLong(1)
                else "photo-${System.currentTimeMillis()}" to 0L
            } ?: ("photo-${System.currentTimeMillis()}" to 0L)
        return PendingPhoto(uri = uri, fileName = name, sizeBytes = size)
    }

    // Gallery / file picker
    val galleryPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> uri?.let { viewModel.addPhoto(resolvePhotoMeta(it)) } }

    // Camera capture
    val cameraPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { captured ->
        if (captured) {
            cameraUri?.let { uri -> viewModel.addPhoto(resolvePhotoMeta(uri)) }
        }
    }

    fun launchCamera() {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "bahari_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BahariMRV")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        cameraUri = uri
        uri?.let { cameraPicker.launch(it) }
    }

    // Date picker state
    val startPickerState = rememberDatePickerState()
    val endPickerState   = rememberDatePickerState()

    LaunchedEffect(projectId) { viewModel.setProjectId(projectId) }

    // ── Date pickers ───────────────────────────────────────────────────────────
    if (showStartDatePicker) {
        DatePickerDialog(
            onDismissRequest = { showStartDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    startPickerState.selectedDateMillis?.let { ms ->
                        viewModel.setReportingPeriodStart(dateFmt.format(Date(ms)))
                    }
                    showStartDatePicker = false
                }) { Text(stringResource(R.string.plant_dialog_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showStartDatePicker = false }) { Text(stringResource(R.string.market_action_cancel)) }
            },
        ) {
            DatePicker(state = startPickerState)
        }
    }

    if (showEndDatePicker) {
        DatePickerDialog(
            onDismissRequest = { showEndDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    endPickerState.selectedDateMillis?.let { ms ->
                        viewModel.setReportingPeriodEnd(dateFmt.format(Date(ms)))
                    }
                    showEndDatePicker = false
                }) { Text(stringResource(R.string.plant_dialog_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showEndDatePicker = false }) { Text(stringResource(R.string.market_action_cancel)) }
            },
        ) {
            DatePicker(state = endPickerState)
        }
    }

    // ── Photo source menu ─────────────────────────────────────────────────────
    if (showPhotoMenu) {
        AlertDialog(
            onDismissRequest = { showPhotoMenu = false },
            title = { Text(stringResource(R.string.plant_photo_menu_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { showPhotoMenu = false; launchCamera() },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Icon(Icons.Default.PhotoCamera, null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.plant_photo_take))
                    }
                    OutlinedButton(
                        onClick = { showPhotoMenu = false; galleryPicker.launch("image/*") },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Icon(Icons.Default.PhotoLibrary, null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.plant_photo_choose))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPhotoMenu = false }) { Text(stringResource(R.string.market_action_cancel)) }
            },
        )
    }

    // ── Shared derived state ──────────────────────────────────────────────────
    val selectedProject = state.availableProjects.find { it.id == state.projectId }
    val selectedPlot = state.availablePlots.find { it.id == state.plotId }
    val selectedSpecies = mangroveSpeciesList.find { it.scientificName == state.species }
    val planted = state.seedlingsPlanted.toIntOrNull()
    val estimate = planted?.let { selectedSpecies?.let { sp -> expectedSurvival(it, sp) } }
    val titleTooLong = state.title.codePointCount(0, state.title.length) > 120
    val missing = buildList {
        if (state.projectId.isBlank()) add(stringResource(R.string.plant_missing_project))
        if (state.plotId.isBlank()) add(stringResource(R.string.plant_missing_plot))
        if (state.species.isBlank()) add(stringResource(R.string.plant_missing_species))
        if (state.methodologyVersion.isBlank()) add(stringResource(R.string.plant_missing_methodology))
        if (state.seedlingsPlanted.isBlank()) add(stringResource(R.string.plant_missing_seedlings))
    }
    val canCreate = missing.isEmpty() && !titleTooLong && !busy && createdActivityId == null

    // ── Main layout ───────────────────────────────────────────────────────────
    Scaffold(
        topBar = {
            BahariAppBar(title = stringResource(R.string.plant_activity_new), onBack = { requestLeave(onBack) })
        },
        bottomBar = {
            if (createdActivityId == null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!canCreate && !busy) {
                            Text(
                                text = when {
                                    titleTooLong -> stringResource(R.string.plant_err_name_too_long)
                                    missing.isNotEmpty() -> stringResource(
                                        R.string.plant_err_add_fields,
                                        missing.joinToString(", "),
                                    )
                                    else -> ""
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        BahariButton(
                            onClick = {
                                viewModel.create(
                                    mapOf(
                                        "teamLead" to teamLead,
                                        "teamSize" to teamSize,
                                        "volunteers" to volunteers,
                                    ),
                                )
                            },
                            variant = BahariButtonVariant.GREEN,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = canCreate,
                        ) {
                            when {
                                state.creating -> {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.plant_btn_creating), fontWeight = FontWeight.Bold)
                                }
                                state.anchoring -> {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.plant_btn_anchoring), fontWeight = FontWeight.Bold)
                                }
                                else -> {
                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.plant_btn_create), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        Text(
                            stringResource(R.string.plant_footer_disclaimer),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        selectedProject?.name ?: state.projectId.ifBlank { stringResource(R.string.plant_no_project_selected) },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(R.string.plant_activity_type_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (createdActivityId == null) {
                // ── Project ────────────────────────────────────────────────
                item {
                    var projectExpanded by remember { mutableStateOf(false) }
                    FieldGroup {
                        ExposedDropdownMenuBox(
                            expanded = projectExpanded,
                            onExpandedChange = { projectExpanded = it },
                        ) {
                            OutlinedTextField(
                                value = selectedProject?.name ?: state.projectId.ifBlank { "" },
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(stringResource(R.string.plant_field_project)) },
                                placeholder = { Text(stringResource(R.string.mon_select_project)) },
                                leadingIcon = { Icon(Icons.Default.FolderOpen, null, modifier = Modifier.size(20.dp)) },
                                trailingIcon = { DropdownChevron(projectExpanded) },
                                modifier = Modifier.fillMaxWidth().menuAnchor(),
                                singleLine = true,
                                shape = MaterialTheme.shapes.small,
                            )
                            if (state.availableProjects.isNotEmpty()) {
                                ExposedDropdownMenu(expanded = projectExpanded, onDismissRequest = { projectExpanded = false }) {
                                    state.availableProjects.forEach { p ->
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(p.name, fontWeight = FontWeight.Medium)
                                                    Text(p.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            },
                                            onClick = { viewModel.setProjectId(p.id); projectExpanded = false },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // ── Plot ───────────────────────────────────────────────────
                item {
                    val activePlots = state.availablePlots.count { it.status.equals("active", ignoreCase = true) }
                    var plotExpanded by remember { mutableStateOf(false) }
                    FieldGroup {
                        ExposedDropdownMenuBox(
                            expanded = plotExpanded,
                            onExpandedChange = { if (!state.plotsLoading) plotExpanded = it },
                        ) {
                            OutlinedTextField(
                                value = when {
                                    state.plotsLoading -> ""
                                    selectedPlot != null -> selectedPlot.label
                                    else -> ""
                                },
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(stringResource(R.string.plant_field_plot)) },
                                placeholder = {
                                    Text(
                                        when {
                                            state.plotsLoading -> stringResource(R.string.mon_loading_plots)
                                            state.availablePlots.isEmpty() && state.projectId.isNotBlank() -> stringResource(R.string.plant_no_plots_found)
                                            else -> stringResource(R.string.mon_select_plot)
                                        }
                                    )
                                },
                                supportingText = selectedPlot?.let {
                                    { Text(it.status + it.areaHectares?.let { ha -> " · " + stringResource(R.string.home_plot_area_ha, ha) }.orEmpty()) }
                                },
                                leadingIcon = { Icon(Icons.Default.Place, null, modifier = Modifier.size(20.dp)) },
                                trailingIcon = {
                                    if (state.plotsLoading) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    } else {
                                        DropdownChevron(plotExpanded)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().menuAnchor(),
                                singleLine = true,
                                shape = MaterialTheme.shapes.small,
                            )
                            if (state.availablePlots.isNotEmpty()) {
                                ExposedDropdownMenu(expanded = plotExpanded, onDismissRequest = { plotExpanded = false }) {
                                    state.availablePlots.forEach { plot ->
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(plot.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                                    Text(plot.status + " · " + stringResource(R.string.home_plot_area_ha, plot.areaHectares ?: "??"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            },
                                            onClick = { viewModel.setPlotId(plot.id); plotExpanded = false },
                                        )
                                    }
                                }
                            }
                        }
                        FieldHint(
                            when {
                                state.plotsLoading -> stringResource(R.string.plant_hint_loading_plots)
                                activePlots > 0 -> stringResource(R.string.plant_hint_active_plots, activePlots)
                                state.availablePlots.isNotEmpty() ->
                                    stringResource(R.string.plant_hint_plot_count, state.availablePlots.size)
                                else -> stringResource(R.string.plant_hint_plots_source)
                            }
                        )
                    }
                }

                // ── Activity name ──────────────────────────────────────────
                item {
                    val used = state.title.codePointCount(0, state.title.length)
                    FieldGroup {
                        OutlinedTextField(
                            value = state.title,
                            onValueChange = viewModel::setTitle,
                            label = { Text(stringResource(R.string.plant_field_activity_name)) },
                            placeholder = { Text(stringResource(R.string.plant_ph_activity_name)) },
                            isError = titleTooLong,
                            singleLine = true,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        FieldHint(
                            text = if (titleTooLong) {
                                stringResource(R.string.plant_err_chars_over, used, used - 120)
                            } else {
                                stringResource(R.string.plant_hint_chars, used)
                            },
                            error = titleTooLong,
                        )
                    }
                }

                // ── Species ────────────────────────────────────────────────
                item {
                    FieldGroup {
                        ExposedDropdownMenuBox(
                            expanded = speciesExpanded,
                            onExpandedChange = { speciesExpanded = it },
                        ) {
                            OutlinedTextField(
                                value = state.species,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(stringResource(R.string.plant_field_species)) },
                                placeholder = { Text(stringResource(R.string.plant_ph_species)) },
                                leadingIcon = { Icon(Icons.Default.Nature, null, modifier = Modifier.size(20.dp)) },
                                trailingIcon = { DropdownChevron(speciesExpanded) },
                                modifier = Modifier.fillMaxWidth().menuAnchor(),
                                singleLine = true,
                                shape = MaterialTheme.shapes.small,
                            )
                            ExposedDropdownMenu(
                                expanded = speciesExpanded,
                                onDismissRequest = { speciesExpanded = false },
                            ) {
                                mangroveSpeciesList.forEach { sp ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(sp.scientificName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                                Text(
                                                    sp.commonName + " · " + stringResource(
                                                        R.string.plant_survival_rate,
                                                        sp.typicalSurvivalRate.replace("-", "–"),
                                                    ),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        },
                                        onClick = { viewModel.setSpecies(sp.scientificName); speciesExpanded = false },
                                    )
                                }
                            }
                        }
                        when {
                            selectedSpecies != null -> Text(
                                listOf(
                                    selectedSpecies.commonName,
                                    selectedSpecies.family,
                                    stringResource(
                                        R.string.plant_typical_survival,
                                        selectedSpecies.typicalSurvivalRate.replace("-", "–"),
                                    ),
                                ).joinToString("  ·  "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            state.species.isNotBlank() -> FieldHint(
                                stringResource(R.string.plant_note_species_unlisted),
                            )
                        }
                    }
                }

                // ── Seedlings planted ──────────────────────────────────────
                item {
                    FieldGroup {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = {
                                val n = planted ?: 0
                                if (n > 0) viewModel.setSeedlingsPlanted((n - 10).coerceAtLeast(0).toString())
                            }) { Icon(Icons.Default.Remove, stringResource(R.string.plant_cd_decrease)) }
                            OutlinedTextField(
                                value = state.seedlingsPlanted,
                                onValueChange = { raw: String ->
                                    viewModel.setSeedlingsPlanted(raw.filter { ch -> ch.isDigit() }.take(7))
                                },
                                label = { Text(stringResource(R.string.plant_field_seedlings)) },
                                placeholder = { Text(stringResource(R.string.plant_ph_zero)) },
                                suffix = {
                                    Text(
                                        " " + stringResource(R.string.plant_suffix_seedlings),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                textStyle = MaterialTheme.typography.displaySmall.merge(tabularFigures),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { viewModel.setSeedlingsPlanted(((planted ?: 0) + 10).toString()) }) {
                                Icon(Icons.Default.Add, stringResource(R.string.plant_cd_increase))
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(100, 250, 500, 1000).forEach { preset ->
                                FilterChip(
                                    selected = planted == preset,
                                    onClick = { viewModel.setSeedlingsPlanted(preset.toString()) },
                                    label = { Text(String.format(Locale.US, "%,d", preset), textAlign = TextAlign.Center) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        FieldHint(
                            if (estimate != null) {
                                stringResource(
                                    R.string.plant_hint_estimate,
                                    fmt(estimate.first),
                                    fmt(estimate.second),
                                    selectedSpecies!!.typicalSurvivalRate.replace("-", "–"),
                                )
                            } else {
                                stringResource(R.string.plant_hint_baseline)
                            }
                        )
                    }
                }

                // ── Methodology ────────────────────────────────────────────
                item {
                    var methodExpanded by remember { mutableStateOf(false) }
                    val selectedMethod = state.availableMethodologies.find { it.version == state.methodologyVersion }
                    FieldGroup {
                        ExposedDropdownMenuBox(
                            expanded = methodExpanded,
                            onExpandedChange = { if (!state.methodologiesLoading) methodExpanded = it },
                        ) {
                            OutlinedTextField(
                                value = when {
                                    selectedMethod != null -> "${selectedMethod.name} · v${selectedMethod.version}"
                                    state.methodologiesLoading -> ""
                                    else -> ""
                                },
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(stringResource(R.string.plant_field_methodology)) },
                                placeholder = {
                                    Text(
                                        when {
                                            state.methodologiesLoading -> stringResource(R.string.mon_loading_methodologies)
                                            state.availableMethodologies.isEmpty() && state.projectId.isNotBlank() -> stringResource(R.string.plant_no_methodologies)
                                            else -> stringResource(R.string.mon_select_methodology)
                                        }
                                    )
                                },
                                leadingIcon = { Icon(Icons.Default.Description, null, modifier = Modifier.size(20.dp)) },
                                trailingIcon = {
                                    if (state.methodologiesLoading) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    } else {
                                        DropdownChevron(methodExpanded)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().menuAnchor(),
                                singleLine = true,
                                shape = MaterialTheme.shapes.small,
                            )
                            if (state.availableMethodologies.isNotEmpty()) {
                                ExposedDropdownMenu(expanded = methodExpanded, onDismissRequest = { methodExpanded = false }) {
                                    state.availableMethodologies.forEach { m ->
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(m.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                                    Text("${m.code} · v${m.version}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            },
                                            onClick = { viewModel.setMethodologyVersion(m.version); methodExpanded = false },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // ── Reporting period ───────────────────────────────────────
                item {
                    FieldGroup {
                        Text(
                            stringResource(R.string.plant_heading_period),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DateButton(stringResource(R.string.plant_date_start), state.reportingPeriodStart, { showStartDatePicker = true }, Modifier.weight(1f))
                            DateButton(stringResource(R.string.plant_date_end), state.reportingPeriodEnd, { showEndDatePicker = true }, Modifier.weight(1f))
                        }
                        FieldHint(stringResource(R.string.plant_hint_period))
                    }
                }
            }

            // ── Activity photos ────────────────────────────────────────────
            item {
                FieldGroup {
                    Text(
                        stringResource(R.string.plant_heading_photos),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    GroupSheet {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .clickable(
                                    enabled = !busy && pendingPhotos.size < 10,
                                    role = Role.Button,
                                    onClick = { showPhotoMenu = true },
                                )
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                Icons.Default.PhotoCamera,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(stringResource(R.string.mon_evidence_add_photos), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    stringResource(R.string.plant_hint_photos, pendingPhotos.size),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        pendingPhotos.forEach { photo ->
                            val stored = photo.uploadedId != null
                            val failed = photo.error != null
                            val tone = when {
                                stored -> ChipTone.POSITIVE
                                failed -> ChipTone.ERROR
                                photo.uploadStatus == PHOTO_UPLOADING -> ChipTone.WARNING
                                else -> ChipTone.NEUTRAL
                            }
                            val word = when {
                                stored -> stringResource(R.string.plant_word_stored)
                                failed -> stringResource(R.string.plant_word_failed)
                                photo.uploadStatus == PHOTO_UPLOADING -> stringResource(R.string.plant_word_uploading)
                                else -> stringResource(R.string.plant_word_queued)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().sheetRow(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        photo.fileName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = photo.error?.resolve()?.takeIf { it.isNotBlank() } ?: formatPhotoSize(photo.sizeBytes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (failed) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                StatusDot(word, tone)
                                if (!stored) {
                                    IconButton(enabled = !busy, onClick = { viewModel.removePhoto(photo) }) {
                                        Icon(Icons.Default.Delete, stringResource(R.string.mon_cd_remove_file, photo.fileName), modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                    if (pendingPhotos.isNotEmpty()) {
                        FieldHint(
                            if (state.uploading) stringResource(
                                R.string.plant_hint_uploading,
                                pendingPhotos.count { it.uploadedId != null },
                                pendingPhotos.size,
                            )
                            else stringResource(R.string.plant_hint_keep_open)
                        )
                    }
                }
            }

            // ── Optional conditions and team ───────────────────────────────
            if (createdActivityId == null) {
                item {
                    Disclosure(
                        title = stringResource(R.string.plant_title_conditions),
                        subtitle = if (state.conditionsAutoFilled) stringResource(R.string.plant_sub_conditions_autofilled) else stringResource(R.string.plant_sub_conditions),
                        trailingValue = stringResource(R.string.plant_added_count, optionalFilled),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        state.conditionsLoading -> stringResource(R.string.plant_cond_fetching)
                                        state.conditionsError != null -> state.conditionsError!!.resolve()
                                        state.conditionsAutoFilled -> stringResource(R.string.plant_cond_autofilled)
                                        else -> stringResource(R.string.plant_cond_hint)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = when {
                                        state.conditionsError != null -> MaterialTheme.colorScheme.error
                                        state.conditionsAutoFilled -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                if (!state.conditionsAttribution.isNullOrBlank() && state.conditionsError == null) {
                                    Text(
                                        text = state.conditionsAttribution!!,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            TextButton(
                                onClick = { viewModel.fetchConditions(force = true) },
                                enabled = !state.conditionsLoading && state.plotId.isNotBlank(),
                            ) {
                                Text(stringResource(if (state.conditionsLoading) R.string.plant_cond_fetching_short else R.string.plant_cond_autofill_btn))
                            }
                        }
                        optionalFields.forEach { (key, label) ->
                            val isNotes = key == "notes" || key == "volunteers"
                            OutlinedTextField(
                                value = optionalValues[key].orEmpty(),
                                onValueChange = { value ->
                                    when (key) {
                                        "weather" -> viewModel.setWeatherCondition(value)
                                        "tide" -> viewModel.setTideCondition(value)
                                        "soil" -> viewModel.setSoilCondition(value)
                                        "teamLead" -> teamLead = value
                                        "teamSize" -> teamSize = value.filter { ch -> ch.isDigit() }.take(4)
                                        "volunteers" -> volunteers = value
                                        else -> viewModel.setNotes(value)
                                    }
                                },
                                label = { Text(label) },
                                placeholder = { Text(optionalPlaceholder(key)) },
                                keyboardOptions = if (key == "teamSize") {
                                    KeyboardOptions(keyboardType = KeyboardType.Number)
                                } else {
                                    KeyboardOptions.Default
                                },
                                singleLine = !isNotes,
                                minLines = if (isNotes) 2 else 1,
                                maxLines = if (isNotes) 4 else 1,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            // ── Result panel ───────────────────────────────────────────────
            if (createdActivityId != null) {
                item {
                    GroupSheet {
                        Row(
                            modifier = Modifier.fillMaxWidth().sheetRow(divider = false),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            StatusDot(stringResource(R.string.plant_word_created), ChipTone.POSITIVE, modifier = Modifier.weight(1f, fill = false))
                            Text(
                                text = listOfNotNull(
                                    selectedPlot?.label ?: createdActivityId.take(8),
                                    planted?.let { stringResource(R.string.plant_seedlings_count, fmt(it)) },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Column(Modifier.fillMaxWidth().sheetRow(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(state.message?.resolve() ?: stringResource(R.string.plant_msg_saved_fallback), style = MaterialTheme.typography.bodyMedium)
                            if (estimate != null) {
                                Text(
                                    stringResource(
                                        R.string.plant_estimate_result,
                                        fmt(estimate.first),
                                        fmt(estimate.second),
                                        selectedSpecies!!.typicalSurvivalRate.replace("-", "–"),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                item {
                    val anchored = state.anchorStatus == "anchored"
                    NavyLedgerCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Link, contentDescription = null, tint = Color(0xFF6EE7B7), modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.plant_anchor_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        }
                        if (state.anchorStatus != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                Box(
                                    Modifier
                                        .size(9.dp)
                                        .background(
                                            if (anchored) Color(0xFF6EE7B7) else Color(0xFFFCD34D),
                                            CircleShape,
                                        )
                                )
                                Text(
                                    if (anchored) stringResource(R.string.plant_anchor_anchored) else stringResource(R.string.plant_anchor_pending),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (anchored) Color(0xFF6EE7B7) else Color(0xFFFCD34D),
                                )
                            }
                        }
                        Text(
                            text = if (!state.explorerUrl.isNullOrBlank()) {
                                stringResource(R.string.plant_anchor_proof_note)
                            } else {
                                stringResource(R.string.plant_anchor_confirm_testnet)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF8FB2CB),
                        )
                        if (!state.explorerUrl.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(state.explorerUrl))) },
                                shape = MaterialTheme.shapes.extraSmall,
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = Color(0xFF6EE7B7),
                                    containerColor = Color.Transparent,
                                ),
                                border = BorderStroke(1.dp, Color(0xFF3D5B73)),
                            ) {
                                Text(stringResource(R.string.plant_view_on_iota))
                                Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                item { ActivityNdviSection(activityId = createdActivityId, canRecapture = true) }

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (hasPendingPhotos || state.uploading) {
                            BahariButton(
                                onClick = viewModel::retryPhotos,
                                variant = BahariButtonVariant.OUTLINED,
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (state.uploading) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(
                                    if (state.uploading) {
                                        stringResource(
                                            R.string.plant_btn_uploading_photos,
                                            pendingPhotos.count { it.uploadedId != null },
                                            pendingPhotos.size,
                                        )
                                    } else {
                                        stringResource(R.string.plant_btn_upload_remaining)
                                    }
                                )
                            }
                        }
                        BahariButton(
                            onClick = { requestLeave { onOpenActivity(createdActivityId) } },
                            variant = BahariButtonVariant.GREEN,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.plant_btn_view_report)) }
                    }
                }
            }

            // ── Feedback ──────────────────────────────────────────────────
            item { state.error?.let { ErrorState(message = it.resolve()) } }
        }
    }
}

// ── Form pieces ───────────────────────────────────────────────────────────────

/** One field plus its hint, spaced tightly so groups read without cards between them. */
@Composable
private fun FieldGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun FieldHint(text: String, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun DropdownChevron(expanded: Boolean) {
    Icon(
        if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun DateButton(label: String, value: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = 56.dp),
        shape = MaterialTheme.shapes.small,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                value.ifBlank { stringResource(R.string.plant_date_not_set) },
                style = MaterialTheme.typography.bodyMedium.merge(tabularFigures),
                fontWeight = if (value.isBlank()) FontWeight.Normal else FontWeight.SemiBold,
                color = if (value.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun optionalPlaceholder(key: String): String = when (key) {
    "weather" -> stringResource(R.string.plant_ph_weather)
    "tide" -> stringResource(R.string.plant_ph_tide)
    "soil" -> stringResource(R.string.plant_ph_soil)
    "teamLead" -> stringResource(R.string.plant_ph_team_lead)
    "teamSize" -> stringResource(R.string.plant_ph_team_size)
    "volunteers" -> stringResource(R.string.plant_ph_volunteers)
    else -> stringResource(R.string.plant_ph_notes)
}

/** Integer arithmetic shared with the report: 1,250 at 70–85% reads 875–1,062. */
private fun expectedSurvival(planted: Int, species: MangroveSpecies): Pair<Int, Int>? {
    val range = species.typicalSurvivalRate.removeSuffix("%").split("-")
    if (range.size != 2) return null
    val low = range[0].trim().toIntOrNull() ?: return null
    val high = range[1].trim().toIntOrNull() ?: return null
    return (planted * low / 100) to (planted * high / 100)
}

private fun fmt(value: Int): String = String.format(Locale.US, "%,d", value)

@Composable
private fun formatPhotoSize(bytes: Long): String = when {
    bytes <= 0 -> stringResource(R.string.plant_size_unavailable)
    bytes >= 1_000_000 -> stringResource(R.string.plant_size_mb, String.format(Locale.US, "%.1f", bytes / 1_000_000.0))
    bytes >= 1_000 -> stringResource(R.string.plant_size_kb, String.format(Locale.US, "%.0f", bytes / 1_000.0))
    else -> stringResource(R.string.plant_size_b, bytes)
}
