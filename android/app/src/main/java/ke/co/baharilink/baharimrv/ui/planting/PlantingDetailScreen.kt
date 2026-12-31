package ke.co.baharilink.baharimrv.ui.planting

import android.content.Intent
import ke.co.baharilink.baharimrv.ui.resolve
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.ActivityDetailDto
import ke.co.baharilink.baharimrv.data.remote.EvidenceViewDto
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.*
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlantingDetailScreen(
    activityId: String,
    onBack: () -> Unit,
    viewModel: PlantingDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(activityId) { viewModel.load(activityId) }

    val currentDetail = (state.detail as? LoadState.Success)?.data?.takeIf { it.id == activityId }
    val photoRefs = remember(activityId, currentDetail?.activityEvidence, currentDetail?.record?.evidence) {
        currentDetail?.activityEvidence.orEmpty()
            .filter { it.id.isNotBlank() && isPhoto(it.kind, it.mediaType) }
            .map { PlantingPhotoRef(it.id, activityId) } +
            currentDetail?.record?.evidence.orEmpty()
                .filter { it.id.isNotBlank() && isPhoto(it.kind, it.mediaType) }
                .map { PlantingPhotoRef(it.id) }
    }
    var selectedPhoto by remember(activityId) { mutableStateOf<PlantingPhotoRef?>(null) }
    val activePhoto = selectedPhoto?.takeIf { it in photoRefs } ?: photoRefs.firstOrNull()

    // A title change must not reset the selection or re-fetch the image.
    LaunchedEffect(activityId, activePhoto) {
        selectedPhoto = activePhoto
        if (activePhoto == null) viewModel.clearImage()
        else viewModel.loadImage(activePhoto.evidenceId, activePhoto.activityId)
    }
    DisposableEffect(activityId, viewModel) {
        onDispose { viewModel.clearImage() }
    }

    var renaming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    if (renaming) {
        AlertDialog(
            onDismissRequest = { if (!state.renaming) renaming = false },
            title = { Text(stringResource(R.string.plant_rename_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name, onValueChange = { name = it },
                        label = { Text(stringResource(R.string.plant_field_activity_name)) },
                        supportingText = { Text(stringResource(R.string.plant_rename_hint)) },
                        singleLine = true, enabled = !state.renaming,
                        isError = name.codePointCount(0, name.length) > 120,
                    )
                    state.renameError?.let { Text(it.resolve(), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !state.renaming && name.codePointCount(0, name.length) <= 120,
                    onClick = { viewModel.rename(activityId, name) { renaming = false } },
                ) { Text(if (state.renaming) stringResource(R.string.plant_saving) else stringResource(R.string.plant_save)) }
            },
            dismissButton = { TextButton(onClick = { renaming = false }, enabled = !state.renaming) { Text(stringResource(R.string.market_action_cancel)) } },
        )
    }
    var showFullScreenPhoto by remember(activityId, activePhoto) { mutableStateOf(false) }
    val imageState = state.image.takeIf { activePhoto != null && state.imageRef == activePhoto }
    val photoBitmap = (imageState as? LoadState.Success)?.data

    Scaffold(
        topBar = {
            BahariAppBar(
                title = stringResource(R.string.plant_detail_title),
                onBack = onBack,
                actions = {
                    if (currentDetail?.canManage == true) {
                        IconButton(onClick = { name = currentDetail.title.orEmpty(); renaming = true }) {
                            Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.plant_rename_title))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (val detail = state.detail) {
                null, is LoadState.Loading -> Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    repeat(3) { SkeletonCard() }
                }
                is LoadState.Error -> ErrorState(
                    text = detail.text,
                    onRetry = { viewModel.load(activityId) },
                )
                is LoadState.Success -> ActivityDetailContent(
                    dto = detail.data,
                    selectedPhoto = activePhoto,
                    imageState = imageState,
                    onSelectPhoto = { selectedPhoto = it },
                    onRetryPhoto = {
                        activePhoto?.let { viewModel.loadImage(it.evidenceId, it.activityId) }
                    },
                    onPhotoClick = { if (photoBitmap != null) showFullScreenPhoto = true },
                )
            }
            if (showFullScreenPhoto && photoBitmap != null) {
                FullScreenPhotoOverlay(bitmap = photoBitmap, onDismiss = { showFullScreenPhoto = false })
            }
        }
    }
}

@Composable
private fun ActivityDetailContent(
    dto: ActivityDetailDto,
    selectedPhoto: PlantingPhotoRef?,
    imageState: LoadState<ImageBitmap>?,
    onSelectPhoto: (PlantingPhotoRef) -> Unit,
    onRetryPhoto: () -> Unit,
    onPhotoClick: () -> Unit,
) {
    val measurements = dto.measurements.orEmpty()
    val species = measurements["species"]?.takeIf { it.isNotBlank() }
        ?: dto.record?.species?.takeIf { it.isNotBlank() }
    val planted = measurements["seedlingsPlanted"]?.trim()?.toIntOrNull()
        ?: dto.record?.plantedCount?.takeIf { it > 0 }
    val activityPhotos = dto.activityEvidence.orEmpty().filter { it.id.isNotBlank() && isPhoto(it.kind, it.mediaType) }
    val monitoringEvidence = dto.record?.evidence.orEmpty()
    val record = dto.record
    val optional = measurements.filterKeys { it !in setOf("species", "seedlingsPlanted", "photoCount") }
        .filterValues { it?.isNotBlank() == true }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = dto.title?.takeIf { it.isNotBlank() }
                        ?: dto.activityType.replaceFirstChar { c -> c.uppercaseChar() },
                    style = MaterialTheme.typography.headlineMedium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = listOfNotNull(
                            dto.plotId.takeIf { it.isNotBlank() },
                            formatPeriod(dto.periodStart, dto.periodEnd),
                        ).joinToString(" · ")
                            .ifBlank { stringResource(R.string.plant_no_plot_period) },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    StatusDot(
                        text = dto.status.replaceFirstChar { c -> c.uppercaseChar() },
                        tone = activityStatusTone(dto.status),
                    )
                }
            }
        }

        item {
            ReportGroup(title = stringResource(R.string.plant_group_outcome)) {
                OutcomeLedger(planted = planted, alive = record?.aliveCount)
            }
        }

        if (dto.activityType == "planting") {
            item { ActivityNdviSection(activityId = dto.id, canRecapture = dto.canManage) }
        }

        item {
            ReportGroup(title = stringResource(R.string.plant_group_field_record)) {
                if (record == null) {
                    GroupSheet {
                        SheetDefRow(
                            stringResource(R.string.plant_label_status),
                            stringResource(R.string.plant_value_no_records),
                            divider = false,
                            muted = true,
                        )
                        SheetDefRow(
                            stringResource(R.string.plant_label_expected_from),
                            stringResource(R.string.plant_value_expected_from),
                            muted = true,
                        )
                    }
                    Text(
                        stringResource(R.string.plant_note_survival_uncomputed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    GroupSheet {
                        val height = record.averageHeightMetres.takeIf { it.isNotBlank() }
                        SheetDefRow(stringResource(R.string.plant_label_species), species ?: stringResource(R.string.plant_value_unspecified), divider = false, muted = species == null)
                        SheetDefRow(
                            stringResource(R.string.plant_label_average_height),
                            height?.let { stringResource(R.string.plant_value_metres, it) } ?: stringResource(R.string.plant_value_not_measured),
                            muted = height == null,
                        )
                        val recordMethod = record.methodologyVersion.takeIf { it.isNotBlank() }
                        if (recordMethod != null && !recordMethod.equals(dto.methodologyVersion, ignoreCase = true)) {
                            SheetDefRow(stringResource(R.string.plant_label_record_methodology), "v${recordMethod.removePrefix("v")}")
                        }
                        SheetDefRow(
                            stringResource(R.string.plant_label_coordinates),
                            "%s, %s".format(Locale.US, f5(record.latitude), f5(record.longitude)),
                        )
                        SheetDefRow(
                            stringResource(R.string.plant_label_gps_accuracy),
                            buildString {
                                append("±").append(String.format(Locale.US, "%.1f m", record.gpsAccuracyMeters))
                                if (record.lowAccuracy) append(" · ").append(stringResource(R.string.plant_note_low_accuracy))
                            },
                            valueColor = if (record.lowAccuracy) MaterialTheme.colorScheme.tertiary else Color.Unspecified,
                        )
                        val flag = record.coordinateFlagLabel?.takeIf { it.isNotBlank() }
                            ?: containmentLabel(record.plotContainment)
                        SheetDefRow(
                            stringResource(R.string.plant_label_boundary_check),
                            flag ?: stringResource(R.string.plant_value_not_evaluated),
                            muted = flag == null,
                            valueColor = if (record.plotContainment.equals("outside", ignoreCase = true)) {
                                MaterialTheme.colorScheme.error
                            } else {
                                Color.Unspecified
                            },
                        )
                        record.distanceOutsideMeters?.takeIf { it > 0.0 }?.let { distance ->
                            SheetDefRow(stringResource(R.string.plant_label_outside_by), String.format(Locale.US, "%.1f m", distance))
                        }
                        SheetDefRow(
                            stringResource(R.string.plant_label_coordinate_source),
                            record.coordinateSource.ifBlank { stringResource(R.string.plant_value_unrecorded) },
                            muted = record.coordinateSource.isBlank(),
                        )
                        SheetDefRow(stringResource(R.string.plant_label_device_captured), formatInstant(record.deviceTimestamp.takeIf { it?.isNotBlank() == true }))
                        SheetDefRow(stringResource(R.string.plant_label_server_receipt), formatInstant(record.serverReceiptTime.takeIf { it?.isNotBlank() == true }))
                        SheetDefRow(
                            stringResource(R.string.plant_label_signed),
                            if (record.signed) stringResource(R.string.plant_yes) else stringResource(R.string.plant_no),
                            valueColor = if (record.signed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                        )
                        SheetDefRow(
                            stringResource(R.string.plant_label_sync),
                            record.syncStatus?.takeIf { it.isNotBlank() } ?: stringResource(R.string.plant_value_not_recorded_title),
                            muted = record.syncStatus.isNullOrBlank(),
                        )
                    }
                    val context = LocalContext.current
                    val mapsPinLabel = stringResource(R.string.plant_maps_pin_activity)
                    TextButton(
                        onClick = {
                            val lat = record.latitude
                            val lon = record.longitude
                            val label = mapsPinLabel
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("geo:$lat,$lon?q=$lat,$lon($label)"),
                                )
                            )
                        },
                        modifier = Modifier.align(Alignment.Start),
                    ) {
                        Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.plant_open_maps))
                    }
                    record.observations?.takeIf { it.isNotBlank() }?.let { observations ->
                        LabeledProse(stringResource(R.string.plant_label_observations), observations)
                    }
                    record.attestationStatement?.takeIf { it.isNotBlank() }?.let { attestation ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                stringResource(R.string.plant_label_attestation),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                attestation,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .hairlineStart(MaterialTheme.colorScheme.outline)
                                    .padding(start = 12.dp),
                            )
                        }
                    } ?: run {
                        Text(
                            stringResource(R.string.plant_no_attestation),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (optional.isNotEmpty()) {
            item {
                Disclosure(
                    title = stringResource(R.string.plant_title_conditions),
                    subtitle = stringResource(R.string.plant_sub_conditions_detail),
                    trailingValue = stringResource(R.string.plant_added_count, optional.size),
                ) {
                    val labels = mapOf(
                        "weather" to stringResource(R.string.plant_opt_weather),
                        "tide" to stringResource(R.string.plant_opt_tide),
                        "soil" to stringResource(R.string.plant_opt_soil),
                        "notes" to stringResource(R.string.plant_opt_notes),
                        "teamLead" to stringResource(R.string.plant_opt_team_lead),
                        "teamSize" to stringResource(R.string.plant_opt_team_size),
                        "volunteers" to stringResource(R.string.plant_opt_volunteers),
                    )
                    GroupSheet {
                        val ordered = optional.toSortedMap().entries.toList()
                        ordered.forEachIndexed { index, entry ->
                            SheetDefRow(
                                labels[entry.key] ?: entry.key.replaceFirstChar { c -> c.uppercaseChar() },
                                entry.value.orEmpty().trim(),
                                divider = index > 0,
                            )
                        }
                    }
                }
            }
        }

        item {
            ReportGroup(title = stringResource(R.string.plant_group_evidence)) {
                EvidenceSubHeading(
                    title = stringResource(R.string.plant_evidence_monitor_title),
                    summary = evidenceSummary(monitoringEvidence),
                )
                if (monitoringEvidence.isEmpty()) {
                    SheetNote(stringResource(R.string.plant_evidence_none))
                } else {
                    EvidenceGrid(count = monitoringEvidence.size) { index ->
                        val evidence = monitoringEvidence[index]
                        EvidenceTile(
                            index = index + 1,
                            isPhoto = evidence.id.isNotBlank() && isPhoto(evidence.kind, evidence.mediaType),
                            glyph = evidence.kind,
                            selected = evidence.id.isNotBlank() &&
                                selectedPhoto?.evidenceId == evidence.id && selectedPhoto?.activityId == null,
                            onClick = { onSelectPhoto(PlantingPhotoRef(evidence.id)) },
                        )
                    }
                    val selectedMonitoring = monitoringEvidence.firstOrNull {
                        it.id.isNotBlank() && selectedPhoto?.activityId == null && selectedPhoto?.evidenceId == it.id
                    }
                    if (selectedMonitoring != null) {
                        SelectedPhotoBlock(
                            caption = stringResource(
                                R.string.plant_caption_photo_media,
                                monitoringEvidence.indexOf(selectedMonitoring) + 1,
                                selectedMonitoring.mediaType,
                            ),
                            capturedAt = selectedMonitoring.capturedAt,
                            sha256 = selectedMonitoring.sha256,
                            imageState = imageState,
                            onRetry = onRetryPhoto,
                            onOpenFullScreen = onPhotoClick,
                        )
                    }
                    val nonPhotos = monitoringEvidence.withIndex().filter {
                        !isPhoto(it.value.kind, it.value.mediaType)
                    }
                    if (nonPhotos.isNotEmpty()) {
                        GroupSheet {
                            nonPhotos.forEachIndexed { position, (index, evidence) ->
                                SheetDefRow(
                                    stringResource(
                                        R.string.plant_evidence_row,
                                        index + 1,
                                        evidence.kind.ifBlank { stringResource(R.string.plant_word_item) },
                                    ),
                                    listOfNotNull(
                                        evidence.mediaType.takeIf { it.isNotBlank() },
                                        shortHash(evidence.sha256).takeIf { evidence.sha256.isNotBlank() },
                                    ).joinToString(" · ").ifBlank { stringResource(R.string.plant_no_preview) },
                                    divider = position > 0,
                                    monospace = true,
                                )
                            }
                        }
                        Text(
                            stringResource(R.string.plant_note_photo_preview_only),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                EvidenceSubHeading(
                    title = stringResource(R.string.plant_evidence_manager_title),
                    summary = if (activityPhotos.isEmpty()) stringResource(R.string.plant_word_none)
                    else stringResource(R.string.plant_summary_photo_many, activityPhotos.size),
                    modifier = Modifier.padding(top = 6.dp),
                )
                if (activityPhotos.isEmpty()) {
                    SheetNote(stringResource(R.string.plant_evidence_no_photos))
                } else {
                    EvidenceGrid(count = activityPhotos.size) { index ->
                        val photo = activityPhotos[index]
                        EvidenceTile(
                            index = index + 1,
                            isPhoto = true,
                            glyph = "photo",
                            selected = selectedPhoto?.activityId == dto.id && selectedPhoto?.evidenceId == photo.id,
                            onClick = { onSelectPhoto(PlantingPhotoRef(photo.id, dto.id)) },
                        )
                    }
                    val selectedActivity = activityPhotos.firstOrNull {
                        selectedPhoto?.activityId == dto.id && selectedPhoto?.evidenceId == it.id
                    }
                    if (selectedActivity != null) {
                        SelectedPhotoBlock(
                            caption = listOfNotNull(
                            stringResource(R.string.plant_photo_numbered, activityPhotos.indexOf(selectedActivity) + 1),
                            selectedActivity.mediaType.takeIf { it.isNotBlank() },
                            formatBytes(selectedActivity.sizeBytes).takeIf { it.isNotBlank() },
                        ).joinToString(" · "),
                            capturedAt = selectedActivity.capturedAt ?: selectedActivity.createdAt,
                            sha256 = selectedActivity.sha256,
                            imageState = imageState,
                            onRetry = onRetryPhoto,
                            onOpenFullScreen = onPhotoClick,
                        )
                    }
                    Disclosure(
                        title = stringResource(R.string.plant_upload_prov_title),
                        subtitle = stringResource(R.string.plant_upload_prov_sub),
                        bordered = false,
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        GroupSheet {
                            activityPhotos.forEachIndexed { index, photo ->
                                SheetDefRow(
                                    stringResource(R.string.plant_photo_numbered, index + 1),
                                    listOfNotNull(
                                        shortHash(photo.sha256),
                                        formatBytes(photo.sizeBytes).takeIf { photo.sizeBytes > 0 },
                                        photo.createdAt.takeIf { it.isNotBlank() }?.let { formatInstant(it) },
                                    ).joinToString(" · "),
                                    divider = index > 0,
                                    monospace = true,
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            val provenance = dto.provenance
            NavyLedgerCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Link, contentDescription = null, tint = Color(0xFF6EE7B7), modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.plant_anchor_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                }
                if (provenance != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(
                            Modifier
                                .size(9.dp)
                                .background(statusColor(provenance.status), CircleShape)
                        )
                        Text(
                            provenance.status.replaceFirstChar { c -> c.uppercaseChar() },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = statusColor(provenance.status),
                        )
                    }
                    ProofField(stringResource(R.string.plant_label_ledger), chainNetworkLabel(provenance.network))
                    ProofField(
                        stringResource(R.string.plant_label_object),
                        provenance.objectId?.takeIf { it.isNotBlank() }?.let { shortHash(it) } ?: stringResource(R.string.plant_value_not_issued),
                        monospace = provenance.objectId?.isNotBlank() == true,
                    )
                    val commitment = record?.contentCommitment?.takeIf { it.isNotBlank() }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.plant_label_content_commitment), style = MaterialTheme.typography.labelSmall)
                        Text(
                            commitment ?: stringResource(R.string.plant_value_not_recorded_title),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (commitment != null) Color(0xFFB9D6E8) else Color(0xFF8FB2CB),
                        )
                    }
                    provenance.explorerUrl?.takeIf { it.isNotBlank() }?.let { explorerUrl ->
                        val context = LocalContext.current
                        OutlinedButton(
                            onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(explorerUrl))) },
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
                    Text(
                        text = if (provenance.objectId.isNullOrBlank()) {
                            stringResource(R.string.plant_anchor_confirm_network, chainNetworkLabel(provenance.network))
                        } else {
                            stringResource(R.string.plant_anchor_proof_note)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF8FB2CB),
                    )
                } else {
                    Text(stringResource(R.string.plant_not_anchored), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.plant_anchor_absent_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF8FB2CB),
                    )
                }
            }
        }

        item {
            Disclosure(
                title = stringResource(R.string.plant_title_technical),
                subtitle = stringResource(R.string.plant_sub_technical),
                trailingValue = dto.methodologyVersion?.takeIf { it.isNotBlank() }?.let { "v${it.removePrefix("v")}" },
            ) {
                GroupSheet {
                    val rows = buildList {
                        add(stringResource(R.string.plant_row_activity_id) to dto.id)
                        add(stringResource(R.string.home_field_project_id) to dto.projectId)
                        add(stringResource(R.string.home_plot_id_label) to dto.plotId)
                        add(stringResource(R.string.plant_row_activity_type) to dto.activityType)
                        add(stringResource(R.string.home_provenance_methodology) to (dto.methodologyVersion?.takeIf { it.isNotBlank() } ?: stringResource(R.string.plant_value_dash)))
                        record?.clientId?.takeIf { it.isNotBlank() }?.let { add(stringResource(R.string.plant_row_client_record) to it) }
                        record?.monitorId?.takeIf { it.isNotBlank() }?.let { add(stringResource(R.string.plant_row_monitor_id) to it) }
                    }
                    rows.forEachIndexed { index, (label, value) ->
                        SheetDefRow(label, value, divider = index > 0, monospace = index < 3)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GroupHeading(title)
        content()
    }
}

/** Planted / alive / survival with a stated source for each — the derived value says it is derived. */
@Composable
private fun OutcomeLedger(planted: Int?, alive: Int?) {
    val shape = MaterialTheme.shapes.small
    val line = MaterialTheme.colorScheme.outlineVariant
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, line, shape),
    ) {
        FigureCell(
            label = stringResource(R.string.plant_fig_planted),
            value = planted?.let { String.format(Locale.US, "%,d", it) } ?: stringResource(R.string.plant_value_none),
            source = if (planted != null) stringResource(R.string.plant_src_baseline) else stringResource(R.string.plant_src_not_recorded),
            absent = planted == null,
            modifier = Modifier.weight(1f).padding(14.dp),
        )
        Box(Modifier.width(1.dp).fillMaxHeight().background(line))
        FigureCell(
            label = stringResource(R.string.plant_fig_alive),
            value = alive?.let { String.format(Locale.US, "%,d", it) } ?: stringResource(R.string.plant_value_none),
            source = if (alive != null) stringResource(R.string.plant_src_monitoring) else stringResource(R.string.plant_src_awaiting_sync),
            absent = alive == null,
            modifier = Modifier.weight(1f).padding(14.dp),
        )
        Box(Modifier.width(1.dp).fillMaxHeight().background(line))
        val survival = planted?.takeIf { it > 0 }?.let { p -> alive?.let { it * 100.0 / p } }
        FigureCell(
            label = stringResource(R.string.plant_fig_survival),
            value = survival?.let { String.format(Locale.US, "%.1f", it) } ?: stringResource(R.string.plant_value_dash),
            source = if (survival != null) stringResource(R.string.plant_src_derived) else stringResource(R.string.plant_src_not_computable),
            absent = survival == null,
            modifier = Modifier.weight(1f).padding(14.dp),
        )
    }
}

@Composable
private fun EvidenceSubHeading(title: String, summary: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EvidenceGrid(count: Int, tile: @Composable (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        (0 until count).chunked(4).forEach { rowRange ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowRange.forEach { index ->
                    Box(Modifier.weight(1f)) { tile(index) }
                }
                repeat(4 - rowRange.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun EvidenceTile(
    index: Int,
    isPhoto: Boolean,
    glyph: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(MaterialTheme.shapes.small)
            .background(colors.surfaceVariant)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) colors.primary else colors.outlineVariant,
                shape = MaterialTheme.shapes.small,
            )
            .then(if (isPhoto) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (isPhoto) Icons.Default.Image else Icons.Default.Description,
            contentDescription = if (isPhoto) stringResource(R.string.plant_cd_photo_preview, index)
                else stringResource(R.string.plant_cd_evidence_preview, glyph, index),
            modifier = Modifier.size(22.dp),
            tint = colors.onSurfaceVariant,
        )
        Text(
            "$index",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurfaceVariant,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 7.dp, top = 5.dp),
        )
    }
}

@Composable
private fun SelectedPhotoBlock(
    caption: String,
    capturedAt: String?,
    sha256: String,
    imageState: LoadState<ImageBitmap>?,
    onRetry: () -> Unit,
    onOpenFullScreen: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(200.dp)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(enabled = imageState is LoadState.Success, onClick = onOpenFullScreen),
        contentAlignment = Alignment.Center,
    ) {
        when (imageState) {
            is LoadState.Success -> Image(
                bitmap = imageState.data,
                contentDescription = stringResource(R.string.plant_cd_selected_photo),
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            null, is LoadState.Loading -> CircularProgressIndicator(modifier = Modifier.size(28.dp))
            is LoadState.Error -> Icon(
                Icons.Default.BrokenImage,
                contentDescription = stringResource(R.string.plant_cd_photo_unavailable),
                modifier = Modifier.size(36.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (imageState is LoadState.Error) {
        Text(imageState.text.resolve(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = onRetry) { Text(stringResource(R.string.common_retry)) }
    }
    GroupSheet {
        SheetDefRow(stringResource(R.string.plant_label_selected), caption, divider = false)
        SheetDefRow(stringResource(R.string.plant_label_captured), formatInstant(capturedAt.takeIf { it?.isNotBlank() == true }))
        SheetDefRow("SHA-256", shortHash(sha256), monospace = true)
    }
    TextButton(onClick = onOpenFullScreen, enabled = imageState is LoadState.Success) {
        Icon(Icons.Default.Fullscreen, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.plant_open_fullscreen))
    }
}

@Composable
private fun SheetNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
    )
}

@Composable
private fun LabeledProse(label: String, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ProofField(label: String, value: String, monospace: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9FC0D8), modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodySmall.let {
                if (monospace) it.copy(fontFamily = FontFamily.Monospace) else it
            },
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFFDFF2FB),
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.25f),
        )
    }
}

@Composable
private fun evidenceSummary(items: List<EvidenceViewDto>): String {
    if (items.isEmpty()) return stringResource(R.string.plant_word_none)
    val photos = items.count { isPhoto(it.kind, it.mediaType) }
    val others = items.filterNot { isPhoto(it.kind, it.mediaType) }
        .groupBy { it.kind.ifBlank { stringResource(R.string.plant_word_item) }.lowercase() }
    val parts = buildList {
        if (photos > 0) add(stringResource(
            if (photos == 1) R.string.plant_summary_photo_one else R.string.plant_summary_photo_many, photos))
        others.forEach { (kind, list) -> add(stringResource(
            if (list.size == 1) R.string.plant_summary_kind_one else R.string.plant_summary_kind_many, list.size, kind)) }
    }
    return parts.joinToString(", ").ifBlank { stringResource(R.string.plant_summary_items, items.size) }
}

@Composable
private fun containmentLabel(containment: String?): String? = when (containment?.lowercase()) {
    "inside" -> stringResource(R.string.plant_contain_inside)
    "outside" -> stringResource(R.string.plant_contain_outside)
    "unknown" -> stringResource(R.string.plant_contain_unknown)
    null, "" -> null
    else -> containment
}

private fun shortHash(value: String): String {
    val text = value.trim()
    return if (text.length <= 14) text else "${text.take(6)}…${text.takeLast(4)}"
}

@Composable
private fun formatBytes(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes >= 1_000_000 -> stringResource(R.string.plant_size_mb, String.format(Locale.US, "%.1f", bytes / 1_000_000.0))
    bytes >= 1_000 -> stringResource(R.string.plant_size_kb, String.format(Locale.US, "%.0f", bytes / 1_000.0))
    else -> stringResource(R.string.plant_size_b, bytes)
}

private fun f5(value: Double): String = String.format(Locale.US, "%.5f", value)

private fun Modifier.hairlineStart(color: Color): Modifier = drawBehind {
    val stroke = 2.dp.toPx()
    drawLine(color, Offset(stroke / 2f, 0f), Offset(stroke / 2f, size.height), stroke)
}

private fun statusColor(status: String): Color = when (status.lowercase()) {
    "anchored" -> Color(0xFF6EE7B7)
    "pending" -> Color(0xFFFCD34D)
    "failed" -> Color(0xFFFCA5A5)
    else -> Color.Unspecified
}

private fun isPhoto(kind: String, mediaType: String): Boolean =
    kind.equals("photo", ignoreCase = true) && mediaType.startsWith("image/", ignoreCase = true)

@Composable
private fun FullScreenPhotoOverlay(bitmap: ImageBitmap, onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable { onDismiss() },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = bitmap,
                contentDescription = stringResource(R.string.plant_cd_selected_photo),
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
            ) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.plant_cd_close_photo), tint = Color.White)
            }
        }
    }
}
