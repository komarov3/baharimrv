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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID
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
import ke.co.baharilink.baharimrv.domain.plotCoordinateFlagChipLabel
import ke.co.baharilink.baharimrv.domain.coordinateSourceLabel
import ke.co.baharilink.baharimrv.domain.formatCoordinateAccuracy
import ke.co.baharilink.baharimrv.domain.syncHeaderSummary
import ke.co.baharilink.baharimrv.location.AudioRecorder
import ke.co.baharilink.baharimrv.location.cleanupOldCaptureTempFiles
import ke.co.baharilink.baharimrv.ui.components.BahariDashedBox
import ke.co.baharilink.baharimrv.ui.components.BahariIconBackground
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.ContextHeader
import ke.co.baharilink.baharimrv.ui.components.ExpandableSection
import ke.co.baharilink.baharimrv.ui.components.IconBackgroundColor
import ke.co.baharilink.baharimrv.ui.components.LedgerCard
import ke.co.baharilink.baharimrv.ui.components.MicroLabel
import ke.co.baharilink.baharimrv.ui.components.SessionAwareToast
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.stateTone

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MonitorScreen(viewModel: MonitorViewModel = hiltViewModel()) {
    val state    by viewModel.state.collectAsStateWithLifecycle()
    val context  = LocalContext.current

    SessionAwareToast(state.message)
    SessionAwareToast(state.error)
    val recorder = remember { AudioRecorder(context) }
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
                viewModel.update { it.copy(error = "The camera did not return a saved photo.") }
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
            viewModel.update { it.copy(error = "Camera could not be opened: ${error.message ?: "unavailable"}") }
        }
    }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.addEvidence(fileEvidenceSelection(it, EvidenceKind.VOICE)) }
    }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.any { it }) viewModel.locate()
        else viewModel.update { it.copy(error = "Location permission is needed for a device location fix.") }
    }
    val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            runCatching { recorder.start() }
                .onSuccess { viewModel.update { it.copy(recording = recorder.isRecording, error = null) } }
                .onFailure { e ->
                    viewModel.update { it.copy(recording = recorder.isRecording, error = e.message ?: "Voice recording could not start") }
                }
        } else viewModel.update { it.copy(error = "Microphone permission is needed to record a voice observation.") }
    }

    fun recordVoice() {
        if (recorder.isRecording || state.recording) {
            val saved = recorder.stop()
            if (saved != null) viewModel.addEvidence(saved)
            viewModel.update {
                it.copy(
                    recording = recorder.isRecording,
                    error = if (saved == null) recorder.lastError ?: "Recording could not be saved" else it.error,
                )
            }
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            runCatching { recorder.start() }
                .onSuccess { viewModel.update { it.copy(recording = recorder.isRecording, error = null) } }
                .onFailure { e ->
                    viewModel.update { it.copy(recording = recorder.isRecording, error = e.message ?: "Voice recording could not start") }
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
            title = { Text("Add photo evidence") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { showPhotoMenu = false; launchCamera() },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Icon(Icons.Default.PhotoCamera, null, modifier = Modifier.size(18.dp))
                        Text("Take photo with camera", modifier = Modifier.padding(start = 8.dp))
                    }
                    OutlinedButton(
                        onClick = { showPhotoMenu = false; galleryPicker.launch("image/*") },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Icon(Icons.Default.PhotoLibrary, null, modifier = Modifier.size(18.dp))
                        Text("Choose from gallery / files", modifier = Modifier.padding(start = 8.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPhotoMenu = false }) { Text("Cancel") } },
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ContextHeader(
                title = "Field monitoring",
                subtitle = "Plot ${state.plotId.ifBlank { "not set" }} · MRV capture",
                trailing = {
                    StatusChip(
                        text = headerSummary.text,
                        tone = headerSummary.tone.toChipTone(),
                    )
                },
            )
        }

        item {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val (gpsLabel, gpsTone) = when (state.coordinateSource) {
                    CoordinateSource.DEVICE_FIX -> {
                        val label = coordinateSourceLabel("gps", state.gpsAccuracy.ifBlank { "?" })
                        label.text to ChipTone.POSITIVE
                    }
                    CoordinateSource.NETWORK -> {
                        val label = coordinateSourceLabel("network", state.gpsAccuracy.ifBlank { "?" })
                        label.text to ChipTone.NEUTRAL
                    }
                    CoordinateSource.MANUAL     -> "Manual coords · unverified" to ChipTone.WARNING
                    CoordinateSource.NONE       -> "No GPS fix yet" to ChipTone.NEUTRAL
                }
                StatusChip(gpsLabel, tone = gpsTone)
                StatusChip("Plot ${state.plotId.ifBlank { "not set" }}", tone = if (state.plotId.isBlank()) ChipTone.WARNING else ChipTone.NEUTRAL)
                if (state.methodologyVersion.isNotBlank()) StatusChip("v${state.methodologyVersion}")
            }
        }

        state.offlineNotice?.let { notice ->
            item {
                LedgerCard(contentPadding = 12.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Warning, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(notice, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    }
                    TextButton(onClick = viewModel::refreshReferenceData) { Text("Retry loading reference data") }
                }
            }
        }

        item {
            LedgerCard {
                MicroLabel("Survival count")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CaptureField(state.aliveCount,   { v -> viewModel.update { it.copy(aliveCount = v) } },   "Alive",   Modifier.weight(1f), KeyboardType.Number)
                    CaptureField(state.plantedCount, { v -> viewModel.update { it.copy(plantedCount = v) } }, "Planted", Modifier.weight(1f), KeyboardType.Number)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CaptureField(state.averageHeight, { v -> viewModel.update { it.copy(averageHeight = v) } }, "Avg height (m)", Modifier.weight(1f), KeyboardType.Decimal)
                    CaptureField(state.species,       { v -> viewModel.update { it.copy(species = v) } },       "Species",        Modifier.weight(1f))
                }
            }
        }

        item {
            OutlinedTextField(
                value = state.observations,
                onValueChange = { value ->
                    if (value.length <= MonitoringRepository.MAX_OBSERVATIONS_LENGTH) {
                        viewModel.update { it.copy(observations = value) }
                    }
                },
                label = { Text("Field observations (optional)") },
                minLines = 3,
                maxLines = 5,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "${state.observations.length}/${MonitoringRepository.MAX_OBSERVATIONS_LENGTH} characters · included in the signed/synced payload",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            BahariDashedBox(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp)
                    .clickable(role = Role.Button, onClickLabel = "Add photo evidence") { showPhotoMenu = true },
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BahariIconBackground(color = IconBackgroundColor.GREEN) {
                        Icon(Icons.Default.PhotoCamera, null, modifier = Modifier.size(20.dp))
                    }
                    Text(
                        if (photoCount > 0) "Photos · $photoCount attached" else "Add photos",
                        style = MaterialTheme.typography.titleSmall,
                        textAlign = TextAlign.Center,
                    )
                    Text("Camera photos keep field coords · gallery photos keep their own time and no claimed GPS", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
        }

        state.evidence.forEachIndexed { index, evidence ->
            item(key = "${evidence.uri}-${index}") {
                LedgerCard(contentPadding = 12.dp) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BahariIconBackground(color = if (evidence.kind == EvidenceKind.PHOTO) IconBackgroundColor.GREEN else IconBackgroundColor.VIOLET) {
                            Icon(
                                if (evidence.kind == EvidenceKind.PHOTO) Icons.Default.PhotoCamera else Icons.Default.Mic,
                                null,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(evidence.originalFileName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val coords = evidence.latitude?.let { lat -> evidence.longitude?.let { lon -> "coords $lat, $lon" } } ?: "coords inherited from record or none"
                            Text("${evidence.kind.name.lowercase()} · hashed on save · $coords", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { viewModel.removeEvidence(index) }) {
                            Icon(Icons.Default.Delete, "Remove ${evidence.originalFileName}", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (evidence.kind == EvidenceKind.VOICE) {
                        OutlinedTextField(
                            value = evidence.transcription.orEmpty(),
                            onValueChange = { text -> viewModel.updateEvidenceTranscription(index, text) },
                            label = { Text("Voice transcript (optional)") },
                            maxLines = 4,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                    }
                }
            }
        }

        item {
            OutlinedButton(onClick = ::recordVoice, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Icon(
                    Icons.Default.Mic,
                    null,
                    modifier = Modifier.size(18.dp),
                    tint = if (state.recording) MaterialTheme.colorScheme.error else LocalContentColor.current,
                )
                Text(
                    text = when { state.recording -> "Stop and attach voice note"; voiceCount > 0 -> "Record another voice observation"; else -> "Voice observation" },
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }

        if (voiceCount > 0 || photoCount > 0) {
            item {
                Text("$photoCount photo · $voiceCount voice attached. Media is SHA-256 hashed before the record is saved locally.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        item {
            val contextSet = state.projectId.isNotBlank() && state.activityId.isNotBlank() && state.plotId.isNotBlank()
            LedgerCard(
                modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Edit plot, activity and GPS") { showPlotSheet = true },
                contentPadding = 12.dp,
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BahariIconBackground(color = IconBackgroundColor.BLUE) {
                        Icon(Icons.Default.Edit, null, modifier = Modifier.size(20.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Plot, activity & location", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (contextSet) "Context set for this record" else "Required before saving",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StatusChip(
                        text = if (contextSet) "Set" else "Required",
                        tone = if (contextSet) ChipTone.POSITIVE else ChipTone.WARNING,
                    )
                }
            }
        }

        state.error?.let { item { Notice(it, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer, Icons.Default.Warning) } }
        state.message?.let { item { Notice(it, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, Icons.Default.Check) } }

        if (state.error == null && state.message == null) {
            item {
                Text("Local commitment fingerprint syncs with your record", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth())
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.small).toggleable(value = state.attested, role = Role.Checkbox, onValueChange = { checked -> viewModel.update { it.copy(attested = checked) } }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = state.attested, onCheckedChange = null)
                Text("I attest that this monitoring record reflects my field observation.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
        }

        item {
            Button(onClick = viewModel::save, enabled = !state.saving && !state.recording, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                if (state.saving) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    Text("Saving on device…", modifier = Modifier.padding(start = 8.dp))
                } else {
                    Text("Save monitoring record")
                }
            }
        }
        val hasSyncableWork = state.pendingCount > 0 || state.pendingEvidenceCount > 0
        item {
            OutlinedButton(onClick = viewModel::syncNow, enabled = hasSyncableWork, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text(
                    when {
                        state.pendingCount > 0 && state.pendingEvidenceCount > 0 -> "Sync ${state.pendingCount} records & ${state.pendingEvidenceCount} uploads"
                        state.pendingCount > 0 -> "Sync ${state.pendingCount} queued records"
                        state.pendingEvidenceCount > 0 -> "Upload ${state.pendingEvidenceCount} pending media files"
                        else -> "No queued records"
                    },
                )
            }
        }

        item {
            ExpandableSection("Submission history (${state.records.size})") {
                if (state.records.isEmpty()) {
                    Text("No field records on this device.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    state.records.forEach { QueuedRecordRow(it, viewModel, state.availablePlots) }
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
                    title = "Plot & location",
                    subtitle = "Identifiers and coordinates carried by this record",
                    trailing = { TextButton(onClick = { showPlotSheet = false }, modifier = Modifier.height(48.dp)) { Text("Done") } },
                )

                state.offlineNotice?.let { notice ->
                    Column {
                        Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = viewModel::refreshReferenceData) { Text("Reload reference data") }
                    }
                }

                var projectExpanded by remember { mutableStateOf(false) }
                val selectedProject = state.availableProjects.find { it.id == state.projectId }
                ExposedDropdownMenuBox(expanded = projectExpanded, onExpandedChange = { if (!state.projectsLoading) projectExpanded = it }) {
                    OutlinedTextField(
                        value = when {
                            state.projectsLoading -> "Loading projects…"
                            selectedProject != null -> selectedProject.name
                            state.availableProjects.isEmpty() -> state.projectId.ifBlank { "No projects loaded — check connection or cache" }
                            else -> "Select a project"
                        },
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Project") },
                        trailingIcon = {
                            if (state.projectsLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(if (projectExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, "Select")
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

                var plotExpanded by remember { mutableStateOf(false) }
                val selectedPlot = state.availablePlots.find { it.id == state.plotId }
                ExposedDropdownMenuBox(expanded = plotExpanded, onExpandedChange = { if (!state.plotsLoading) plotExpanded = it }) {
                    OutlinedTextField(
                        value = when {
                            state.plotsLoading -> "Loading plots…"
                            selectedPlot != null -> "${selectedPlot.label} · ${selectedPlot.status}"
                            state.availablePlots.isEmpty() && state.projectId.isNotBlank() -> "No plots loaded — check connection or cache"
                            else -> if (state.plotId.isBlank()) "Select a plot" else state.plotId
                        },
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Plot") },
                        trailingIcon = {
                            if (state.plotsLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(if (plotExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, "Select")
                        },
                        modifier = Modifier.fillMaxWidth().menuAnchor(),
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                    )
                    if (state.availablePlots.isNotEmpty()) {
                        ExposedDropdownMenu(expanded = plotExpanded, onDismissRequest = { plotExpanded = false }) {
                            state.availablePlots.forEach { plot ->
                                DropdownMenuItem(
                                    text = { Column { Text(plot.label, fontWeight = FontWeight.Medium); Text("${plot.status} · ${plot.areaHectares ?: "??"} ha", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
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
                            state.activitiesLoading -> "Loading activities…"
                            selectedActivity != null -> "${selectedActivity.activityType} · ${selectedActivity.status}"
                            state.availableActivities.isEmpty() && state.projectId.isNotBlank() -> "No activities loaded — check connection or cache"
                            else -> if (state.activityId.isBlank()) "Select an activity" else state.activityId
                        },
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Activity") },
                        trailingIcon = {
                            if (state.activitiesLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(if (activityExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, "Select")
                        },
                        modifier = Modifier.fillMaxWidth().menuAnchor(),
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                    )
                    if (state.availableActivities.isNotEmpty()) {
                        ExposedDropdownMenu(expanded = activityExpanded, onDismissRequest = { activityExpanded = false }) {
                            state.availableActivities.forEach { act ->
                                DropdownMenuItem(
                                    text = { Column { Text("${act.activityType} · ${act.status}", fontWeight = FontWeight.Medium); Text(act.id.take(16) + "…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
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
                            state.methodologiesLoading -> "Loading methodologies…"
                            selectedMethod != null -> "${selectedMethod.name} · v${selectedMethod.version}"
                            state.availableMethodologies.isEmpty() -> "No methodologies loaded — check connection or cache"
                            else -> if (state.methodologyVersion.isBlank()) "Select methodology" else state.methodologyVersion
                        },
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Methodology") },
                        trailingIcon = {
                            if (state.methodologiesLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(if (methodExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, "Select")
                        },
                        modifier = Modifier.fillMaxWidth().menuAnchor(),
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                    )
                    if (state.availableMethodologies.isNotEmpty()) {
                        ExposedDropdownMenu(expanded = methodExpanded, onDismissRequest = { methodExpanded = false }) {
                            state.availableMethodologies.forEach { m ->
                                DropdownMenuItem(
                                    text = { Column { Text(m.name, fontWeight = FontWeight.Medium); Text("${m.code} · v${m.version}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                                    onClick = { viewModel.update { it.copy(methodologyVersion = m.version) }; methodExpanded = false },
                                )
                            }
                        }
                    }
                }

                OutlinedButton(onClick = ::readLocation, enabled = !state.locating, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Icon(Icons.Default.LocationOn, null, modifier = Modifier.size(18.dp))
                    Text(if (state.locating) "  Reading location…" else "  Use device location", modifier = Modifier.padding(start = 4.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CaptureField(state.latitude,  viewModel::setLatitude,  "Latitude",  Modifier.weight(1f), KeyboardType.Decimal)
                    CaptureField(state.longitude, viewModel::setLongitude, "Longitude", Modifier.weight(1f), KeyboardType.Decimal)
                }
                CaptureField(state.gpsAccuracy, viewModel::setGpsAccuracy, "Location accuracy (m)", keyboardType = KeyboardType.Decimal)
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
                val captureCoordinateFlag = remember(plotFlagReference, state.latitude, state.longitude, state.gpsAccuracy, state.coordinateSource) {
                    plotFlagReference?.let { ref ->
                        evaluatePlotCoordinateFlag(
                            ref = ref,
                            latitude = state.latitude.trim().toDoubleOrNull(),
                            longitude = state.longitude.trim().toDoubleOrNull(),
                            accuracyMeters = state.gpsAccuracy.trim().toDoubleOrNull(),
                            coordinateSource = state.coordinateSource.toStorageValue(),
                        )
                    }
                }
                if (captureCoordinateFlag != null) {
                    PlotCoordinateFlagBanner(captureCoordinateFlag, showNonBlockingNote = true)
                }
                Text("Manual coordinates are allowed but marked unverified. Network provider fixes are labelled network, never satellite GPS.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    "Non-blocking check · saving is never blocked and coordinates are never adjusted. Plot geometry comes from the on-device cache.",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@Composable
private fun QueuedRecordRow(item: MonitoringWithEvidence, viewModel: MonitorViewModel, plots: List<PlotDto>) {
    val record = item.record
    var confirmDiscard by remember { mutableStateOf(false) }

    LedgerCard(contentPadding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${record.plotId.ifBlank { "Plot" }} • ${record.species}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            StatusChip(record.syncState.name.replace('_', ' '), tone = stateTone(record.syncState.name))
        }
        val locationLabel = coordinateSourceLabel(record.coordinateSource, formatCoordinateAccuracy(record.gpsAccuracyMeters)).text
        Text("${record.aliveCount}/${record.plantedCount} alive • ${record.averageHeightMeters} m avg • $locationLabel", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val recordPlot = plots.firstOrNull { it.id == record.plotId }
        if (recordPlot != null) {
            val recordFlag = remember(recordPlot, record.latitude, record.longitude, record.gpsAccuracyMeters, record.coordinateSource) {
                evaluatePlotCoordinateFlag(
                    buildPlotGeometryReference(
                        recordPlot.boundary?.type,
                        recordPlot.boundary?.coordinates,
                        recordPlot.latitude,
                        recordPlot.longitude,
                        recordPlot.areaHectares,
                    ),
                    record.latitude, record.longitude, record.gpsAccuracyMeters, record.coordinateSource,
                )
            }
            Row(modifier = Modifier.padding(top = 4.dp)) {
                StatusChip(plotCoordinateFlagChipLabel(recordFlag), tone = coordinateFlagChipTone(recordFlag.level))
            }
        }
        if (record.observations.isNotBlank()) {
            Text("Notes: ${record.observations}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        Text("${item.evidence.size} evidence • ${item.evidence.joinToString { "${it.kind.name.lowercase()}: ${it.uploadState.name}" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        item.evidence.filter { it.uploadState.name == "FAILED" && !it.lastError.isNullOrBlank() }.take(2).forEach { failedEv ->
            Text("Media error: ${failedEv.lastError}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        ExpandableSection("Record IDs & commitment", initiallyExpanded = false) {
            Text("Client ID: ${record.clientId}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            Text("Server ID: ${record.serverId ?: "Not assigned"}", style = MaterialTheme.typography.bodySmall)
            Text("Commitment: ${record.contentCommitment.take(20)}…", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        record.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

        when (record.syncState) {
            SyncState.ON_DEVICE -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { viewModel.retryRecord(record.clientId) }) { Text("Retry") }
                    TextButton(onClick = { confirmDiscard = true }) { Text("Discard local draft", color = MaterialTheme.colorScheme.error) }
                }
            }

            SyncState.SYNC_FAILED -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { viewModel.retryRecord(record.clientId) }) { Text("Retry") }
                    TextButton(onClick = { viewModel.copyAsNewDraft(record.clientId) }) { Text("Copy as new draft") }
                    TextButton(onClick = { confirmDiscard = true }) { Text("Discard", color = MaterialTheme.colorScheme.error) }
                }
            }

            SyncState.SYNC_CONFLICT -> {
                Text(
                    record.lastError ?: "Server already has a different record with this clientId. Resubmit corrections as a new record (new clientId).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Text(
                    "Resubmitting as a new draft gives it a fresh clientId and copies media bytes. The original conflict is kept until you discard it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { viewModel.copyAsNewDraft(record.clientId) }) { Text("Resubmit as new draft") }
                    TextButton(onClick = { confirmDiscard = true }) { Text("Discard local copy", color = MaterialTheme.colorScheme.error) }
                }
            }

            SyncState.UPLOADING -> {
                Text("Upload in progress — local draft cannot be discarded while uploading.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            else -> Unit
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard local draft?") },
            text = {
                Text(
                    "This deletes only the unsynced local draft on this device and its local media files. Any copy already on the server is not affected. This cannot be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDiscard = false
                        viewModel.discardRecord(record.clientId)
                    },
                ) { Text("Discard local draft", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text("Keep draft") }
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
