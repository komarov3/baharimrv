package ke.co.baharilink.baharimrv.ui.monitor

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.EvidenceKind
import ke.co.baharilink.baharimrv.data.local.MonitoringWithEvidence
import ke.co.baharilink.baharimrv.data.local.SyncState
import ke.co.baharilink.baharimrv.data.remote.PlotDto
import ke.co.baharilink.baharimrv.data.repository.EvidenceSelection
import ke.co.baharilink.baharimrv.data.repository.MonitoringRepository
import ke.co.baharilink.baharimrv.domain.COORDINATE_FLAG_CAUTION
import ke.co.baharilink.baharimrv.domain.COORDINATE_FLAG_OK
import ke.co.baharilink.baharimrv.domain.HeaderChipTone
import ke.co.baharilink.baharimrv.domain.PlotCoordinateFlag
import ke.co.baharilink.baharimrv.domain.buildPlotGeometryReference
import ke.co.baharilink.baharimrv.domain.evaluatePlotCoordinateFlag
import ke.co.baharilink.baharimrv.domain.withMockLocationFinding
import ke.co.baharilink.baharimrv.domain.plotCoordinateFlagChipLabel
import ke.co.baharilink.baharimrv.domain.coordinateSourceLabel
import ke.co.baharilink.baharimrv.domain.formatCoordinateAccuracy
import ke.co.baharilink.baharimrv.domain.syncHeaderSummary
import ke.co.baharilink.baharimrv.location.AudioRecorder
import ke.co.baharilink.baharimrv.location.cleanupOldCaptureTempFiles
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.resolve
import ke.co.baharilink.baharimrv.ui.components.BahariDashedBox
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.ContextHeader
import ke.co.baharilink.baharimrv.ui.components.Disclosure
import ke.co.baharilink.baharimrv.ui.components.GroupHeading
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.SessionAwareToast
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.StatusDot
import ke.co.baharilink.baharimrv.ui.components.StickyFooter
import ke.co.baharilink.baharimrv.ui.components.groupThousands
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.stateTone

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MonitorScreen(
    onOpenHistory: () -> Unit = {},
    viewModel: MonitorViewModel = hiltViewModel(),
) {
    val state    by viewModel.state.collectAsStateWithLifecycle()
    val context  = LocalContext.current

    SessionAwareToast(state.message?.resolve())
    SessionAwareToast(state.error?.resolve())
    val recorder = remember { AudioRecorder(context) }
    // Read once per composition: the camera intent below is not a composable and needs the word.
    val unavailableText = stringResource(R.string.market_unavailable)
    var showPlotSheet  by remember { mutableStateOf(false) }
    var showPhotoMenu  by remember { mutableStateOf(false) }
    // Survives rotation/process recreation without losing which temp file the camera wrote.
    var pendingCameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) { onDispose { recorder.cancelRecording() } }

    fun galleryPhotoSelection(uri: Uri): EvidenceSelection = EvidenceSelection(
        uri = uri,
        kind = EvidenceKind.PHOTO,
        originalFileName = context.displayName(uri) ?: "photo-${System.currentTimeMillis()}.jpg",
        mimeType = context.contentResolver.getType(uri) ?: "image/*",
        // Gallery photos use EXIF / DATE_TAKEN time and do NOT borrow form GPS coords.
        capturedAtEpochMs = galleryCaptureTimestamp(context, uri),
    )

    fun fileEvidenceSelection(uri: Uri, kind: EvidenceKind): EvidenceSelection = EvidenceSelection(
        uri = uri,
        kind = kind,
        originalFileName = context.displayName(uri) ?: "${kind.name.lowercase()}-${System.currentTimeMillis()}",
        mimeType = context.contentResolver.getType(uri) ?: if (kind == EvidenceKind.PHOTO) "image/*" else "audio/*",
        capturedAtEpochMs = System.currentTimeMillis(),
    )

    val galleryPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.addEvidence(galleryPhotoSelection(it), attachCurrentLocation = false) }
    }
    val cameraPicker = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { captured ->
        val path = pendingCameraPath
        pendingCameraPath = null
        if (captured && path != null) {
            val file = File(path)
            if (file.isFile && file.length() > 0L) {
                viewModel.addEvidence(
                    EvidenceSelection(
                        uri = Uri.fromFile(file),
                        kind = EvidenceKind.PHOTO,
                        originalFileName = file.name,
                        mimeType = "image/jpeg",
                        capturedAtEpochMs = System.currentTimeMillis(),
                    ),
                    attachCurrentLocation = true, // live camera photo taken at current field position
                )
            } else {
                runCatching { file.delete() }
                viewModel.update { it.copy(error = UiText(R.string.mon_error_camera_no_photo)) }
            }
        } else if (!captured && path != null) {
            runCatching { File(path).delete() }
        }
    }

    fun launchCamera() {
        runCatching { cleanupOldCaptureTempFiles(context.cacheDir) }
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "camera-${UUID.randomUUID()}.jpg")
        try {
            file.createNewFile()
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            pendingCameraPath = file.absolutePath
            cameraPicker.launch(uri)
        } catch (error: Exception) {
            runCatching { file.delete() }
            pendingCameraPath = null
            viewModel.update { it.copy(error = UiText(R.string.mon_error_camera_open, listOf(error.message ?: unavailableText))) }
        }
    }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.addEvidence(fileEvidenceSelection(it, EvidenceKind.VOICE)) }
    }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.any { it }) viewModel.locate()
        else viewModel.update { it.copy(error = UiText(R.string.mon_error_location_permission)) }
    }
    val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            runCatching { recorder.start() }
                .onSuccess { viewModel.update { it.copy(recording = recorder.isRecording, error = null) } }
                .onFailure { e ->
                    viewModel.update { it.copy(recording = recorder.isRecording, error = dynamicOrRaw(e.message, R.string.mon_error_voice_start)) }
                }
        } else viewModel.update { it.copy(error = UiText(R.string.mon_error_mic_permission)) }
    }

    fun recordVoice() {
        if (recorder.isRecording || state.recording) {
            val saved = recorder.stop()
            if (saved != null) viewModel.addEvidence(saved)
            viewModel.update {
                it.copy(
                    recording = recorder.isRecording,
                    error = if (saved == null) dynamicOrRaw(recorder.lastError, R.string.mon_error_recording_not_saved) else it.error,
                )
            }
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            runCatching { recorder.start() }
                .onSuccess { viewModel.update { it.copy(recording = recorder.isRecording, error = null) } }
                .onFailure { e ->
                    viewModel.update { it.copy(recording = recorder.isRecording, error = dynamicOrRaw(e.message, R.string.mon_error_voice_start)) }
                }
        } else audioPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    fun readLocation() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (granted) viewModel.locate()
        else locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    val photoCount = state.evidence.count { it.kind == EvidenceKind.PHOTO }
    val voiceCount = state.evidence.count { it.kind == EvidenceKind.VOICE }
    // Blank plot means "not set" in every readout that shows it, resolved once per composition.
    val plotLabel = if (state.plotId.isBlank()) stringResource(R.string.mon_value_not_set) else state.plotId
    val noProjectsLoaded = stringResource(R.string.mon_no_projects_loaded)
    val headerSummary = syncHeaderSummary(
        pendingCount = state.pendingCount,
        pendingEvidenceCount = state.pendingEvidenceCount,
        conflictCount = state.conflictCount,
        failedCount = state.failedCount,
        failedEvidenceCount = state.failedEvidenceCount,
    )

    if (showPhotoMenu) {
        AlertDialog(
            onDismissRequest = { showPhotoMenu = false },
            title = { Text(stringResource(R.string.mon_photo_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { showPhotoMenu = false; launchCamera() },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Icon(Icons.Default.PhotoCamera, null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.mon_photo_take_camera), modifier = Modifier.padding(start = 8.dp))
                    }
                    OutlinedButton(
                        onClick = { showPhotoMenu = false; galleryPicker.launch("image/*") },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Icon(Icons.Default.PhotoLibrary, null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.mon_photo_choose_gallery), modifier = Modifier.padding(start = 8.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPhotoMenu = false }) { Text(stringResource(R.string.market_action_cancel)) } },
        )
    }

    if (state.coordinateAckPrompt) {
        AlertDialog(
            onDismissRequest = viewModel::dismissCoordinateAcknowledgement,
            title = { Text(stringResource(R.string.mon_coord_ack_title)) },
            text = {
                Text(viewModel.coordinateAckBody().resolve(), style = MaterialTheme.typography.bodyMedium)
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmCoordinateAcknowledgement) {
                    Text(stringResource(R.string.mon_coord_ack_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissCoordinateAcknowledgement) {
                    Text(stringResource(R.string.mon_coord_ack_back))
                }
            },
        )
    }


    // Head line 1 = the two things that can be wrong, head line 2 = the metadata they belong to.
    val (gpsLabel, gpsTone) = when (state.coordinateSource) {
        CoordinateSource.DEVICE_FIX -> coordinateSourceLabel("gps", state.gpsAccuracy.ifBlank { "?" }).text.resolve() to ChipTone.POSITIVE
        CoordinateSource.NETWORK    -> coordinateSourceLabel("network", state.gpsAccuracy.ifBlank { "?" }).text.resolve() to ChipTone.NEUTRAL
        CoordinateSource.MANUAL     -> stringResource(R.string.mon_gps_manual) to ChipTone.WARNING
        CoordinateSource.NONE       -> stringResource(R.string.mon_gps_none) to ChipTone.NEUTRAL
    }
    val contextSet = state.projectId.isNotBlank() && state.activityId.isNotBlank() && state.plotId.isNotBlank()
    val contextProject = state.availableProjects.find { it.id == state.projectId }
    val contextActivity = state.availableActivities.find { it.id == state.activityId }
    val contextSummary = listOfNotNull(
        contextProject?.name ?: state.projectId.ifBlank { null },
        state.plotId.ifBlank { null },
        contextActivity?.activityType ?: state.activityId.ifBlank { null },
        state.methodologyVersion.ifBlank { null }?.let { stringResource(R.string.mon_version_chip, it) },
    ).joinToString(" · ")
    val hasSyncableWork = state.pendingCount > 0 || state.pendingEvidenceCount > 0
    val syncLabel = when {
        state.pendingCount > 0 && state.pendingEvidenceCount > 0 -> stringResource(R.string.mon_sync_records_and_uploads, state.pendingCount, state.pendingEvidenceCount)
        state.pendingCount > 0 -> stringResource(R.string.mon_sync_records, state.pendingCount)
        state.pendingEvidenceCount > 0 -> stringResource(R.string.mon_sync_uploads, state.pendingEvidenceCount)
        else -> stringResource(R.string.mon_sync_none)
    }
    val queueCounts = queueCountsLine(
        state.pendingCount,
        state.pendingEvidenceCount,
        state.conflictCount,
        state.failedCount,
        state.failedEvidenceCount,
    ).resolveJoined()
    val queueBuckets = remember(state.records) { bucketQueue(state.records) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            BahariAppBar(
                title = stringResource(R.string.mon_title),
                subtitle = stringResource(R.string.mon_subtitle_plot, plotLabel),
                actions = {
                    IconButton(onClick = onOpenHistory) {
                        Icon(Icons.Default.List, contentDescription = stringResource(R.string.mon_submission_history_count, state.records.size))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item(key = "head") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusDot(gpsLabel, tone = gpsTone, modifier = Modifier.weight(1f, fill = false))
                        StatusDot(headerSummary.text.resolve(), tone = headerSummary.tone.toChipTone())
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusChip(stringResource(R.string.mon_chip_plot, plotLabel), tone = if (state.plotId.isBlank()) ChipTone.WARNING else ChipTone.NEUTRAL)
                        if (state.methodologyVersion.isNotBlank()) StatusChip(stringResource(R.string.mon_version_chip, state.methodologyVersion))
                        if (photoCount > 0 || voiceCount > 0) {
                            Text(
                                stringResource(R.string.mon_counts_photos_voice, photoCount, voiceCount),
                                style = MaterialTheme.typography.labelSmall.merge(TabularFigures),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Surfaced above the fold: a stale cache is why the context row reads
            // "Required before saving". The plot sheet keeps its own copy of the action.
            state.offlineNotice?.let { notices ->
                item(key = "offline-notice") {
                    val notice = notices.resolveJoined(" ")
                    GroupSheet {
                        Column(modifier = Modifier.sheetRow(divider = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.Warning, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(notice, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            }
                            TextButton(onClick = viewModel::refreshReferenceData, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.mon_action_reload_reference)) }
                        }
                    }
                }
            }

            // Records the person did not just capture appear in this queue after a claim, which is
            // only explainable in the place they show up.
            state.recoveredCaptures?.notice()?.let { recovered ->
                item(key = "recovered-captures") {
                    GroupSheet {
                        Column(modifier = Modifier.sheetRow(divider = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.Check, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(recovered.resolve(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            }
                            TextButton(onClick = viewModel::acknowledgeRecoveredCaptures, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.mon_action_ack_recovered)) }
                        }
                    }
                }
            }

            item(key = "counts") {
                MonitorGroup(stringResource(R.string.onboarding_check_survival)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CaptureField(state.aliveCount,   { v -> viewModel.update { it.copy(aliveCount = v) } },   stringResource(R.string.mon_field_alive),   Modifier.weight(1f), KeyboardType.Number)
                        CaptureField(state.plantedCount, { v -> viewModel.update { it.copy(plantedCount = v) } }, stringResource(R.string.mon_field_planted), Modifier.weight(1f), KeyboardType.Number)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CaptureField(state.averageHeight, { v -> viewModel.update { it.copy(averageHeight = v) } }, stringResource(R.string.mon_field_avg_height), Modifier.weight(1f), KeyboardType.Decimal)
                        CaptureField(state.species,       { v -> viewModel.update { it.copy(species = v) } },       stringResource(R.string.onboarding_field_species),        Modifier.weight(1f))
                    }
                    Text(
                        stringResource(R.string.mon_survival_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item(key = "observations") {
                MonitorGroup(stringResource(R.string.mon_observations_label)) {
                    OutlinedTextField(
                        value = state.observations,
                        onValueChange = { value ->
                            if (value.length <= MonitoringRepository.MAX_OBSERVATIONS_LENGTH) {
                                viewModel.update { it.copy(observations = value) }
                            }
                        },
                        label = { Text(stringResource(R.string.mon_observations_label)) },
                        minLines = 3,
                        maxLines = 5,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        stringResource(R.string.mon_observations_counter, state.observations.length, MonitoringRepository.MAX_OBSERVATIONS_LENGTH),
                        style = MaterialTheme.typography.bodySmall.merge(TabularFigures),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = when {
                                state.environmentLoading -> stringResource(R.string.mon_env_fetching)
                                state.environmentError != null -> stringResource(state.environmentError!!.id)
                                state.environmentInserted -> stringResource(R.string.mon_env_added)
                                else -> ""
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.environmentError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { viewModel.autofillEnvironmentIntoObservations() },
                            enabled = !state.environmentLoading,
                        ) {
                            Text(stringResource(if (state.environmentLoading) R.string.plant_cond_fetching_short else R.string.mon_env_autofill))
                        }
                    }
                }
            }

            item(key = "evidence") {
                MonitorGroup(stringResource(R.string.mon_group_evidence)) {
                    BahariDashedBox(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.mon_photo_dialog_title)) { showPhotoMenu = true },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Default.PhotoCamera, null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    if (photoCount > 0) stringResource(R.string.mon_evidence_photos_attached, photoCount) else stringResource(R.string.mon_evidence_add_photos),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(stringResource(R.string.mon_evidence_camera_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (state.evidence.isNotEmpty()) {
                        GroupSheet {
                            state.evidence.forEachIndexed { index, evidence ->
                                EvidenceRow(evidence, index, viewModel, divider = index > 0)
                            }
                        }
                    }
                    OutlinedButton(onClick = ::recordVoice, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                        Icon(
                            Icons.Default.Mic,
                            null,
                            modifier = Modifier.size(18.dp),
                            tint = if (state.recording) MaterialTheme.colorScheme.error else LocalContentColor.current,
                        )
                        Text(
                            text = when { state.recording -> stringResource(R.string.mon_voice_stop); voiceCount > 0 -> stringResource(R.string.mon_voice_again); else -> stringResource(R.string.mon_voice_label) },
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                    if (voiceCount > 0 || photoCount > 0) {
                        Text(
                            stringResource(R.string.mon_evidence_media_note, photoCount, voiceCount),
                            style = MaterialTheme.typography.bodySmall.merge(TabularFigures),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item(key = "context") {
                MonitorGroup(stringResource(R.string.mon_group_context)) {
                    GroupSheet {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .sheetRow(divider = false)
                                .clip(MaterialTheme.shapes.extraSmall)
                                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.mon_cd_edit_context)) { showPlotSheet = true },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    if (contextSet) stringResource(R.string.mon_context_set) else stringResource(R.string.mon_context_required),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (contextSummary.isNotBlank()) {
                                    Text(
                                        contextSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            StatusDot(
                                text = if (contextSet) stringResource(R.string.mon_chip_set) else stringResource(R.string.mon_chip_required),
                                tone = if (contextSet) ChipTone.POSITIVE else ChipTone.WARNING,
                            )
                            Icon(Icons.Default.Edit, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            item(key = "attest-and-save") {
                StickyFooter {
                    state.error?.let { Notice(it.resolve(), MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer, Icons.Default.Warning) }
                    state.message?.let { Notice(it.resolve(), MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, Icons.Default.Check) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(MaterialTheme.shapes.small)
                            .toggleable(value = state.attested, role = Role.Checkbox, onValueChange = { checked -> viewModel.update { it.copy(attested = checked) } }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = state.attested, onCheckedChange = null)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(R.string.mon_attest_label), style = MaterialTheme.typography.bodyMedium)
                            if (state.error == null && state.message == null) {
                                Text(
                                    stringResource(R.string.mon_attest_note),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                    if (!state.canCapture) {
                        Text(
                            stringResource(R.string.mon_role_blocked_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = viewModel::save,
                        enabled = !state.saving && !state.recording && state.canCapture,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        if (state.saving) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Text(stringResource(R.string.mon_action_saving), modifier = Modifier.padding(start = 8.dp))
                        } else {
                            Text(stringResource(R.string.mon_action_save))
                        }
                    }
                    OutlinedButton(onClick = viewModel::syncNow, enabled = hasSyncableWork, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                        Text(syncLabel)
                    }
                }
            }

            item(key = "history") {
                MonitorGroup(stringResource(R.string.mon_submission_history_count, state.records.size)) {
                    GroupSheet {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .sheetRow(divider = false)
                                .heightIn(min = 48.dp)
                                .clip(MaterialTheme.shapes.extraSmall)
                                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.mon_cd_open_history)) { onOpenHistory() },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                queueCounts,
                                style = MaterialTheme.typography.bodySmall.merge(TabularFigures),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                Icons.Default.KeyboardArrowRight,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    // ── Plot & GPS bottom sheet ────────────────────────────────────────────────
    if (showPlotSheet) {
        ModalBottomSheet(onDismissRequest = { showPlotSheet = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ContextHeader(
                    title = stringResource(R.string.mon_sheet_plot_location_title),
                    subtitle = stringResource(R.string.mon_sheet_plot_location_subtitle),
                    trailing = { TextButton(onClick = { showPlotSheet = false }, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.mon_action_done)) } },
                )

                state.offlineNotice?.let { notices ->
                    val notice = notices.resolveJoined(" ")
                    Column {
                        Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = viewModel::refreshReferenceData) { Text(stringResource(R.string.mon_action_reload_reference)) }
                    }
                }

                var projectExpanded by remember { mutableStateOf(false) }
                val selectedProject = state.availableProjects.find { it.id == state.projectId }
                ExposedDropdownMenuBox(expanded = projectExpanded, onExpandedChange = { if (!state.projectsLoading) projectExpanded = it }) {
                    OutlinedTextField(
                        value = when {
                            state.projectsLoading -> stringResource(R.string.mon_loading_projects)
                            selectedProject != null -> selectedProject.name
                            state.availableProjects.isEmpty() -> state.projectId.ifBlank { noProjectsLoaded }
                            else -> stringResource(R.string.mon_select_project)
                        },
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(stringResource(R.string.market_label_project)) },
                        trailingIcon = {
                            if (state.projectsLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(if (projectExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, stringResource(R.string.mon_cd_select))
                        },
                        modifier = Modifier.fillMaxWidth().menuAnchor(),
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                    )
                    if (state.availableProjects.isNotEmpty()) {
                        ExposedDropdownMenu(expanded = projectExpanded, onDismissRequest = { projectExpanded = false }) {
                            state.availableProjects.forEach { p ->
                                DropdownMenuItem(
                                    text = { Column { Text(p.name, fontWeight = FontWeight.Medium); Text(p.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                                    onClick = { viewModel.selectProject(p.id); projectExpanded = false },
                                )
                            }
                        }
                    }
                }

                val unknownToken = stringResource(R.string.mon_value_unknown)
                var plotExpanded by remember { mutableStateOf(false) }
                val selectedPlot = state.availablePlots.find { it.id == state.plotId }
                ExposedDropdownMenuBox(expanded = plotExpanded, onExpandedChange = { if (!state.plotsLoading) plotExpanded = it }) {
                    OutlinedTextField(
                        value = when {
                            state.plotsLoading -> stringResource(R.string.mon_loading_plots)
                            selectedPlot != null -> stringResource(R.string.queue_filter_tally, selectedPlot.label, selectedPlot.status)
                            state.availablePlots.isEmpty() && state.projectId.isNotBlank() -> stringResource(R.string.mon_no_plots_loaded)
                            else -> if (state.plotId.isBlank()) stringResource(R.string.mon_select_plot) else state.plotId
                        },
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(stringResource(R.string.mon_field_plot)) },
                        trailingIcon = {
                            if (state.plotsLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(if (plotExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, stringResource(R.string.mon_cd_select))
                        },
                        modifier = Modifier.fillMaxWidth().menuAnchor(),
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                    )
                    if (state.availablePlots.isNotEmpty()) {
                        ExposedDropdownMenu(expanded = plotExpanded, onDismissRequest = { plotExpanded = false }) {
                            state.availablePlots.forEach { plot ->
                                DropdownMenuItem(
                                    text = { Column { Text(plot.label, fontWeight = FontWeight.Medium); Text(stringResource(R.string.mon_menu_plot_meta, plot.status, plot.areaHectares ?: unknownToken), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                                    onClick = { viewModel.update { it.copy(plotId = plot.id) }; plotExpanded = false },
                                )
                            }
                        }
                    }
                }

                var activityExpanded by remember { mutableStateOf(false) }
                val selectedActivity = state.availableActivities.find { it.id == state.activityId }
                ExposedDropdownMenuBox(expanded = activityExpanded, onExpandedChange = { if (!state.activitiesLoading) activityExpanded = it }) {
                    OutlinedTextField(
                        value = when {
                            state.activitiesLoading -> stringResource(R.string.mon_loading_activities)
                            selectedActivity != null -> stringResource(R.string.queue_filter_tally, selectedActivity.activityType, selectedActivity.status)
                            state.availableActivities.isEmpty() && state.projectId.isNotBlank() -> stringResource(R.string.mon_no_activities_loaded)
                            else -> if (state.activityId.isBlank()) stringResource(R.string.mon_select_activity) else state.activityId
                        },
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(stringResource(R.string.mon_field_activity)) },
                        trailingIcon = {
                            if (state.activitiesLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(if (activityExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, stringResource(R.string.mon_cd_select))
                        },
                        modifier = Modifier.fillMaxWidth().menuAnchor(),
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                    )
                    if (state.availableActivities.isNotEmpty()) {
                        ExposedDropdownMenu(expanded = activityExpanded, onDismissRequest = { activityExpanded = false }) {
                            state.availableActivities.forEach { act ->
                                DropdownMenuItem(
                                    text = { Column { Text(stringResource(R.string.queue_filter_tally, act.activityType, act.status), fontWeight = FontWeight.Medium); Text(act.id.take(16) + "…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                                    onClick = { viewModel.update { it.copy(activityId = act.id) }; activityExpanded = false },
                                )
                            }
                        }
                    }
                }

                var methodExpanded by remember { mutableStateOf(false) }
                val selectedMethod = state.availableMethodologies.find { "${it.code} ${it.version}" == state.methodologyVersion || it.id == state.methodologyVersion || it.version == state.methodologyVersion }
                ExposedDropdownMenuBox(expanded = methodExpanded, onExpandedChange = { if (!state.methodologiesLoading) methodExpanded = it }) {
                    OutlinedTextField(
                        value = when {
                            state.methodologiesLoading -> stringResource(R.string.mon_loading_methodologies)
                            selectedMethod != null -> stringResource(R.string.mon_menu_methodology_meta, selectedMethod.name, selectedMethod.version)
                            state.availableMethodologies.isEmpty() -> stringResource(R.string.mon_no_methodologies_loaded)
                            else -> if (state.methodologyVersion.isBlank()) stringResource(R.string.mon_select_methodology) else state.methodologyVersion
                        },
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(stringResource(R.string.home_provenance_methodology)) },
                        trailingIcon = {
                            if (state.methodologiesLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(if (methodExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, stringResource(R.string.mon_cd_select))
                        },
                        modifier = Modifier.fillMaxWidth().menuAnchor(),
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                    )
                    if (state.availableMethodologies.isNotEmpty()) {
                        ExposedDropdownMenu(expanded = methodExpanded, onDismissRequest = { methodExpanded = false }) {
                            state.availableMethodologies.forEach { m ->
                                DropdownMenuItem(
                                    text = { Column { Text(m.name, fontWeight = FontWeight.Medium); Text(stringResource(R.string.mon_menu_methodology_meta, m.code, m.version), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                                    onClick = { viewModel.update { it.copy(methodologyVersion = m.version) }; methodExpanded = false },
                                )
                            }
                        }
                    }
                }

                OutlinedButton(onClick = ::readLocation, enabled = !state.locating, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Icon(Icons.Default.LocationOn, null, modifier = Modifier.size(18.dp))
                    Text(if (state.locating) stringResource(R.string.mon_action_reading_location) else stringResource(R.string.mon_action_use_device_location), modifier = Modifier.padding(start = 4.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CaptureField(state.latitude,  viewModel::setLatitude,  stringResource(R.string.mon_field_latitude),  Modifier.weight(1f), KeyboardType.Decimal)
                    CaptureField(state.longitude, viewModel::setLongitude, stringResource(R.string.mon_field_longitude), Modifier.weight(1f), KeyboardType.Decimal)
                }
                CaptureField(state.gpsAccuracy, viewModel::setGpsAccuracy, stringResource(R.string.mon_field_accuracy), keyboardType = KeyboardType.Decimal)
                val plotFlagReference = remember(state.plotId, state.availablePlots) {
                    state.availablePlots.firstOrNull { it.id == state.plotId }?.let { plot ->
                        buildPlotGeometryReference(
                            plot.boundary?.type,
                            plot.boundary?.coordinates,
                            plot.latitude,
                            plot.longitude,
                            plot.areaHectares,
                        )
                    }
                }
                val captureCoordinateFlag = remember(plotFlagReference, state.latitude, state.longitude, state.gpsAccuracy, state.coordinateSource, state.coordinateMocked) {
                    plotFlagReference?.let { ref ->
                        val geometry = evaluatePlotCoordinateFlag(
                            ref = ref,
                            latitude = state.latitude.trim().toDoubleOrNull(),
                            longitude = state.longitude.trim().toDoubleOrNull(),
                            accuracyMeters = state.gpsAccuracy.trim().toDoubleOrNull(),
                            coordinateSource = state.coordinateSource.toStorageValue(),
                        )
                        // Shown while the capture is still editable, because the banner text is the
                        // only place a monitor learns the record will be flagged on review.
                        if (state.coordinateMocked) withMockLocationFinding(geometry) else geometry
                    }
                }
                if (captureCoordinateFlag != null) {
                    PlotCoordinateFlagBanner(captureCoordinateFlag, showNonBlockingNote = true)
                }
                Text(stringResource(R.string.mon_manual_coords_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ── Supporting composables & pure helpers ──────────────────────────────────────

private fun HeaderChipTone.toChipTone(): ChipTone = when (this) {
    HeaderChipTone.POSITIVE -> ChipTone.POSITIVE
    HeaderChipTone.WARNING -> ChipTone.WARNING
    HeaderChipTone.ERROR -> ChipTone.ERROR
    HeaderChipTone.NEUTRAL -> ChipTone.NEUTRAL
}

@Composable
private fun Notice(text: String, container: Color, content: Color, icon: ImageVector?) {
    Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = container, contentColor = content) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) Icon(icon, null, modifier = Modifier.size(16.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }
    }
}

private fun coordinateFlagChipTone(level: String): ChipTone = when (level) {
    COORDINATE_FLAG_OK -> ChipTone.POSITIVE
    COORDINATE_FLAG_CAUTION -> ChipTone.WARNING
    "warning" -> ChipTone.ERROR
    else -> ChipTone.NEUTRAL
}

@Composable
private fun PlotCoordinateFlagBanner(flag: PlotCoordinateFlag, showNonBlockingNote: Boolean) {
    val (container, content) = when (flag.level) {
        COORDINATE_FLAG_OK -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        COORDINATE_FLAG_CAUTION -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = container, contentColor = content) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusChip(plotCoordinateFlagChipLabel(flag), tone = coordinateFlagChipTone(flag.level))
            Text(flag.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            if (showNonBlockingNote) {
                Text(
                    stringResource(R.string.mon_coordinate_nonblocking_note),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

/**
 * Platform text when there is any, named app copy when the platform stayed silent. The raw resource
 * carries the foreign string through untouched, resolved in composition like every other line.
 */
private fun dynamicOrRaw(message: String?, @StringRes fallback: Int): UiText =
    message?.let { UiText(R.string.mon_text_raw, listOf(it)) } ?: UiText(fallback)

/** Tabular figures so record counts and coordinates align down a column. */
private val TabularFigures = TextStyle(fontFeatureSettings = "tnum")

/** A labelled group: the small uppercase heading the wireframe uses, then its content. */
@Composable
private fun MonitorGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GroupHeading(title)
        content()
    }
}

/** One attached file: name, the verbatim provenance line, remove, and the transcript editor for voice. */
@Composable
private fun EvidenceRow(
    evidence: EvidenceSelection,
    index: Int,
    viewModel: MonitorViewModel,
    divider: Boolean,
) {
    Column(modifier = Modifier.sheetRow(divider), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                evidence.originalFileName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { viewModel.removeEvidence(index) }) {
                Icon(Icons.Default.Delete, stringResource(R.string.mon_cd_remove_file, evidence.originalFileName), modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
            }
        }
        val lat = evidence.latitude
        val lon = evidence.longitude
        val coords = if (lat != null && lon != null) {
            stringResource(R.string.mon_evidence_coords, lat, lon)
        } else {
            stringResource(R.string.mon_evidence_coords_inherited)
        }
        Text(
            stringResource(R.string.mon_evidence_line, evidence.kind.name.lowercase(), coords),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (evidence.kind == EvidenceKind.VOICE) {
            OutlinedTextField(
                value = evidence.transcription.orEmpty(),
                onValueChange = { text -> viewModel.updateEvidenceTranscription(index, text) },
                label = { Text(stringResource(R.string.mon_field_voice_transcript)) },
                maxLines = 4,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }
}

@Composable
internal fun QueuedRecordRow(
    item: MonitoringWithEvidence,
    viewModel: MonitorViewModel,
    plots: List<PlotDto>,
    divider: Boolean,
) {
    val record = item.record
    var confirmDiscard by remember(record.clientId) { mutableStateOf(false) }

    Column(modifier = Modifier.sheetRow(divider), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val recordPlotLabel = if (record.plotId.isBlank()) stringResource(R.string.mon_field_plot) else record.plotId
            Text(stringResource(R.string.mon_queued_plot_species, recordPlotLabel, record.species), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            StatusDot(record.syncState.name.replace('_', ' '), tone = stateTone(record.syncState.name))
        }
        val locationLabel = coordinateSourceLabel(record.coordinateSource, formatCoordinateAccuracy(record.gpsAccuracyMeters)).text.resolve()
        Text(
            stringResource(
                R.string.mon_queued_counts,
                groupThousands(record.aliveCount.toString()),
                groupThousands(record.plantedCount.toString()),
                groupThousands(record.averageHeightMeters.toString()),
                locationLabel,
            ),
            style = MaterialTheme.typography.bodySmall.merge(TabularFigures),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val recordPlot = plots.firstOrNull { it.id == record.plotId }
        if (recordPlot != null) {
            val recordFlag = remember(recordPlot, record.latitude, record.longitude, record.gpsAccuracyMeters, record.coordinateSource, record.locationMocked) {
                val geometry = evaluatePlotCoordinateFlag(
                    buildPlotGeometryReference(
                        recordPlot.boundary?.type,
                        recordPlot.boundary?.coordinates,
                        recordPlot.latitude,
                        recordPlot.longitude,
                        recordPlot.areaHectares,
                    ),
                    record.latitude, record.longitude, record.gpsAccuracyMeters, record.coordinateSource,
                )
                // The queued list has to agree with what the server will show a reviewer for the
                // same bytes; the chip stays on containment because the claim does not change it.
                if (record.locationMocked) withMockLocationFinding(geometry) else geometry
            }
            Row {
                StatusChip(plotCoordinateFlagChipLabel(recordFlag), tone = coordinateFlagChipTone(recordFlag.level))
            }
        }
        if (record.observations.isNotBlank()) {
            Text(stringResource(R.string.mon_queued_notes, record.observations), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        Text(stringResource(R.string.mon_queued_evidence, item.evidence.size, item.evidence.joinToString { "${it.kind.name.lowercase()}: ${it.uploadState.name}" }), style = MaterialTheme.typography.bodySmall.merge(TabularFigures), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        item.evidence.filter { it.uploadState.name == "FAILED" && !it.lastError.isNullOrBlank() }.take(2).forEach { failedEv ->
            Text(stringResource(R.string.mon_queued_media_error, failedEv.lastError.orEmpty()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        val notAssigned = stringResource(R.string.mon_value_not_assigned)
        Disclosure(title = stringResource(R.string.mon_disclosure_ids_title), bordered = false, modifier = Modifier.padding(top = 2.dp)) {
            Text(stringResource(R.string.mon_record_client_id, record.clientId), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            Text(stringResource(R.string.mon_record_server_id, record.serverId ?: notAssigned), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.mon_record_commitment, record.contentCommitment.take(20)), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        record.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

        when (record.syncState) {
            SyncState.ON_DEVICE -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { viewModel.retryRecord(record.clientId) }) { Text(stringResource(R.string.common_retry)) }
                    TextButton(onClick = { confirmDiscard = true }) { Text(stringResource(R.string.mon_action_discard_local_draft), color = MaterialTheme.colorScheme.error) }
                }
            }

            SyncState.SYNC_FAILED -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { viewModel.retryRecord(record.clientId) }) { Text(stringResource(R.string.common_retry)) }
                    TextButton(onClick = { viewModel.copyAsNewDraft(record.clientId) }) { Text(stringResource(R.string.mon_action_copy_as_draft)) }
                    TextButton(onClick = { confirmDiscard = true }) { Text(stringResource(R.string.mon_action_discard), color = MaterialTheme.colorScheme.error) }
                }
            }

            SyncState.SYNC_CONFLICT -> {
                Text(
                    record.lastError ?: stringResource(R.string.mon_conflict_explainer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Text(
                    stringResource(R.string.mon_conflict_resubmit_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { viewModel.copyAsNewDraft(record.clientId) }) { Text(stringResource(R.string.mon_action_resubmit_draft)) }
                    TextButton(onClick = { confirmDiscard = true }) { Text(stringResource(R.string.mon_action_discard_local_copy), color = MaterialTheme.colorScheme.error) }
                }
            }

            SyncState.UPLOADING -> {
                Text(stringResource(R.string.mon_uploading_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            else -> Unit
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.mon_discard_dialog_title)) },
            text = {
                Text(
                    stringResource(R.string.mon_discard_dialog_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDiscard = false
                        viewModel.discardRecord(record.clientId)
                    },
                ) { Text(stringResource(R.string.mon_action_discard_local_draft), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.mon_action_keep_draft)) }
            },
        )
    }
}

@Composable
private fun CaptureField(value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, keyboardType: KeyboardType = KeyboardType.Text) {
    OutlinedTextField(value = value, onValueChange = onValueChange, label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = keyboardType), singleLine = true, shape = MaterialTheme.shapes.small, modifier = modifier.fillMaxWidth())
}

private fun Context.displayName(uri: Uri): String? = runCatching {
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
}.getOrNull()

private fun galleryCaptureTimestamp(context: Context, uri: Uri): Long {
    readExifCaptureTime(context, uri)?.let { return it }
    queryDateTaken(context, uri)?.let { return it }
    return System.currentTimeMillis()
}

private fun readExifCaptureTime(context: Context, uri: Uri): Long? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { stream ->
        val exif = ExifInterface(stream)
        val raw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
        raw?.let { value ->
            runCatching { SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(value)?.time }.getOrNull()
        }
    }
}.getOrNull()?.takeIf { it > 0L }

private fun queryDateTaken(context: Context, uri: Uri): Long? = runCatching {
    context.contentResolver.query(
        uri,
        arrayOf(MediaStore.Images.ImageColumns.DATE_TAKEN),
        null,
        null,
        null,
    )?.use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0).takeIf { it > 0L } else null
    }
}.getOrNull()
