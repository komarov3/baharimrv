package ke.co.baharilink.baharimrv.ui.verification

import android.media.MediaPlayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.graphics.BitmapFactory
import ke.co.baharilink.baharimrv.data.remote.ActivityEvidenceDto
import ke.co.baharilink.baharimrv.data.remote.ActivityNdviDto
import ke.co.baharilink.baharimrv.data.remote.ActivityNdviReadingDto
import ke.co.baharilink.baharimrv.data.remote.EvidenceViewDto
import ke.co.baharilink.baharimrv.data.remote.MonitoringRecordViewDto
import ke.co.baharilink.baharimrv.domain.HashVerification
import ke.co.baharilink.baharimrv.domain.SharedDownload
import ke.co.baharilink.baharimrv.domain.attestationBadgeLabel
import ke.co.baharilink.baharimrv.domain.coordinateSourceIsSatellite
import ke.co.baharilink.baharimrv.domain.verificationCoordinateSourceLabel
import ke.co.baharilink.baharimrv.domain.openSharedFile
import ke.co.baharilink.baharimrv.domain.shareSharedFile
import ke.co.baharilink.baharimrv.domain.survivalPercentLabel
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.domain.COORDINATE_FLAG_CAUTION
import ke.co.baharilink.baharimrv.domain.COORDINATE_FLAG_OK
import ke.co.baharilink.baharimrv.domain.plotCoordinateFlagChipLabelForParts
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.KeyValue
import ke.co.baharilink.baharimrv.ui.components.LedgerCard
import ke.co.baharilink.baharimrv.ui.components.MicroLabel
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.stateTone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Locale

/** Owns one MediaPlayer instance and releases it whenever playback stops or the composable leaves composition. */
class VoicePlayerController {
    var playingId: String? by mutableStateOf(null)
        private set
    var busyId: String? by mutableStateOf(null)
        private set
    var errorMessage: String? by mutableStateOf(null)
        private set
    var errorEvidenceId: String? by mutableStateOf(null)
        private set

    private var mediaPlayer: MediaPlayer? = null

    fun toggle(scope: CoroutineScope, evidenceId: String, loader: suspend () -> VoiceDownloadResult) {
        if (busyId == evidenceId) return
        if (playingId == evidenceId) {
            stopPlayback()
            return
        }
        releasePlayerOnly()
        playingId = null
        errorMessage = null
        errorEvidenceId = null
        busyId = evidenceId
        scope.launch {
            val result = try {
                loader()
            } catch (cancelled: CancellationException) {
                busyId = null
                throw cancelled
            } catch (error: Exception) {
                VoiceDownloadResult(error = error.message ?: "Audio download failed")
            }
            val file = result.file
            if (file == null) {
                if (busyId == evidenceId) busyId = null
                errorEvidenceId = evidenceId
                errorMessage = result.error ?: "Audio recording could not be downloaded"
                return@launch
            }
            try {
                val mp = MediaPlayer()
                mediaPlayer = mp
                mp.setDataSource(file.absolutePath)
                mp.setOnCompletionListener { finished ->
                    if (mediaPlayer === finished) mediaPlayer = null
                    runCatching { finished.release() }
                    if (playingId == evidenceId) playingId = null
                }
                mp.setOnErrorListener { failed, _, _ ->
                    if (mediaPlayer === failed) mediaPlayer = null
                    runCatching { failed.release() }
                    playingId = null
                    busyId = null
                    errorEvidenceId = evidenceId
                    errorMessage = "This device could not play the recording format."
                    true
                }
                mp.prepare()
                mp.start()
                if (busyId == evidenceId) busyId = null
                playingId = evidenceId
            } catch (error: Exception) {
                runCatching { mediaPlayer?.release() }
                mediaPlayer = null
                playingId = null
                busyId = null
                errorEvidenceId = evidenceId
                errorMessage = "Could not start audio playback: ${error.message ?: "player error"}"
            }
        }
    }

    fun stopPlayback() {
        releasePlayerOnly()
        playingId = null
        busyId = null
    }

    fun release() {
        releasePlayerOnly()
        playingId = null
        busyId = null
        errorMessage = null
        errorEvidenceId = null
    }

    private fun releasePlayerOnly() {
        mediaPlayer?.let { player ->
            runCatching { player.stop() }
            runCatching { player.release() }
        }
        mediaPlayer = null
    }
}

@Composable
fun VerificationEvidenceSection(
    state: VerificationUiState,
    viewModel: VerificationViewModel,
) {
    val player = remember { VoicePlayerController() }
    DisposableEffect(Unit) {
        onDispose { player.release() }
    }
    var fullScreenPhoto by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }

    val records = state.monitoringRecords
    val signedCount = records.count { it.signed }
    val unsignedCount = records.size - signedCount
    val lowAccuracyCount = records.count { it.lowAccuracy }
    val nonSatelliteCount = records.count { coordinateSourceIsSatellite(it.coordinateSource).not() }

    MicroLabel("Evidence and monitoring records")

    if (state.detailLoading) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }

    if (state.detailError != null) {
        LedgerCard(contentPadding = 12.dp) {
            Text("Some evidence data could not be loaded", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
            Text(state.detailError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = viewModel::loadEvidenceDetail, enabled = !state.detailLoading, modifier = Modifier.height(48.dp)) {
                Text(if (state.detailLoading) "Retrying…" else "Retry evidence load")
            }
        }
    }

    LedgerCard(contentPadding = 12.dp) {
        Text("Evidence summary", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusChip("${records.size} monitoring record${if (records.size == 1) "" else "s"}", tone = ChipTone.NEUTRAL)
            StatusChip("$signedCount signed", tone = if (signedCount > 0 && unsignedCount == 0) ChipTone.POSITIVE else ChipTone.NEUTRAL)
        }
        if (unsignedCount > 0) {
            Text(
                "Warning: $unsignedCount unsigned record(s) — not signed monitor attestations.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (lowAccuracyCount > 0 || nonSatelliteCount > 0) {
            Text(
                listOfNotNull(
                    if (lowAccuracyCount > 0) "$lowAccuracyCount low-accuracy GPS record(s)" else null,
                    if (nonSatelliteCount > 0) "$nonSatelliteCount non-satellite or unrecorded coordinate source(s)" else null,
                ).joinToString(" • "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        state.detail?.let { detail ->
            Text(
                "Activity ${detail.title?.takeIf { t -> t.isNotBlank() } ?: detail.activityType} • status ${detail.status} • methodology ${detail.methodologyVersion ?: "unspecified"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (records.isEmpty() && !state.detailLoading) {
        EmptyState("No monitoring records", "The server returned no field monitoring records for this activity.")
    } else {
        records.forEachIndexed { index, record ->
            MonitoringRecordCard(
                record = record,
                index = index,
                state = state,
                viewModel = viewModel,
                player = player,
                highlighted = state.highlightedRecordId != null && state.highlightedRecordId == record.id,
                onPreviewPhoto = { label, bytes -> fullScreenPhoto = label to bytes },
            )
        }
    }

    val activityEvidence = state.detail?.activityEvidence.orEmpty()
    if (activityEvidence.isNotEmpty()) {
        MicroLabel("Activity-level evidence (${activityEvidence.size})")
        activityEvidence.forEach { item ->
            ActivityEvidenceCard(
                item = item,
                state = state,
                viewModel = viewModel,
                player = player,
                onPreviewPhoto = { label, bytes -> fullScreenPhoto = label to bytes },
            )
        }
    }

    state.detail?.ndvi?.let { ndvi ->
        NdviCorroborationCard(ndvi)
    }

    state.detail?.measurements?.takeIf { it.isNotEmpty() }?.let { measurements ->
        LedgerCard(contentPadding = 12.dp) {
            Text("Reported measurements", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            measurements.entries.sortedBy { it.key }.forEach { (key, value) ->
                KeyValue(key.replace('_', ' '), value)
            }
        }
    }

    val preview = fullScreenPhoto
    if (preview != null) {
        val (label, data) = preview
        Dialog(
            onDismissRequest = { fullScreenPhoto = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val bmp = remember(data) { android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap() }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = label,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    TextButton(
                        onClick = { fullScreenPhoto = null },
                        modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
                    ) { Text("Close", color = Color.White) }
                }
            }
        }
    }
}

@Composable
private fun MonitoringRecordCard(
    record: MonitoringRecordViewDto,
    index: Int,
    state: VerificationUiState,
    viewModel: VerificationViewModel,
    player: VoicePlayerController,
    highlighted: Boolean,
    onPreviewPhoto: (String, ByteArray) -> Unit,
) {
    LedgerCard(
        contentPadding = 12.dp,
        modifier = Modifier.border(
            width = if (highlighted) 2.dp else 0.dp,
            color = if (highlighted) MaterialTheme.colorScheme.primary else Color.Transparent,
            shape = MaterialTheme.shapes.medium,
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Monitoring record ${index + 1}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusChip(
                text = attestationBadgeLabel(record.signed),
                tone = if (record.signed) ChipTone.POSITIVE else ChipTone.WARNING,
            )
        }
        if (!record.signed) {
            Text(
                "Unsigned record: no signed identity attestation was verified on the server.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        record.monitorId?.let { KeyValue("Monitor", it, monospace = true) }
        record.id?.let { KeyValue("Record ID", it, monospace = true) }
        KeyValue("Alive / planted", "${record.aliveCount} / ${record.plantedCount}")
        KeyValue("Survival", survivalPercentLabel(record.aliveCount, record.plantedCount))
        KeyValue("Average height", record.averageHeightMetres.takeIf { it.isNotBlank() }?.let { "$it m" } ?: "Not recorded")
        KeyValue("Species", record.species.ifBlank { "Not recorded" })
        KeyValue("Methodology version", record.methodologyVersion.ifBlank { "Unspecified" })
        KeyValue("Device timestamp", formatInstant(record.deviceTimestamp))
        KeyValue("Server receipt time", formatInstant(record.serverReceiptTime))
        KeyValue("GPS accuracy", String.format(Locale.US, "±%.1f m", record.gpsAccuracyMeters))
        if (record.lowAccuracy) {
            StatusChip("Low GPS accuracy", tone = ChipTone.WARNING)
        }
        KeyValue("Coordinates", String.format(Locale.US, "%.5f, %.5f", record.latitude, record.longitude))
        KeyValue(
            "Coordinate source",
            verificationCoordinateSourceLabel(record.coordinateSource),
            valueColor = if (coordinateSourceIsSatellite(record.coordinateSource)) Color.Unspecified else MaterialTheme.colorScheme.tertiary,
        )
        record.coordinateFlagLabel?.takeIf { it.isNotBlank() }?.let { flagLabel ->
            val flagTone = when (record.coordinateFlagLevel) {
                COORDINATE_FLAG_OK -> ChipTone.POSITIVE
                COORDINATE_FLAG_CAUTION -> ChipTone.WARNING
                "warning" -> ChipTone.ERROR
                else -> ChipTone.NEUTRAL
            }
            Row(modifier = Modifier.padding(top = 4.dp)) {
                StatusChip(
                    plotCoordinateFlagChipLabelForParts(record.plotContainment, record.plotContainmentBasis),
                    tone = flagTone,
                )
            }
            Text(flagLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        record.observations?.takeIf { it.isNotBlank() }?.let { observations ->
            Text("Observations", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(observations, style = MaterialTheme.typography.bodyMedium)
        }
        record.attestationStatement?.takeIf { it.isNotBlank() }?.let { statement ->
            Text("Attestation statement", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(statement, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }

        if (record.evidence.isEmpty()) {
            Text("No evidence files attached to this record.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            MicroLabel("Evidence files (${record.evidence.size})")
            record.evidence.forEach { evidence ->
                EvidenceViewBlock(
                    evidence = evidence,
                    state = state,
                    viewModel = viewModel,
                    player = player,
                    activityIdForScope = null,
                    onPreviewPhoto = onPreviewPhoto,
                )
            }
        }
    }
}

@Composable
private fun ActivityEvidenceCard(
    item: ActivityEvidenceDto,
    state: VerificationUiState,
    viewModel: VerificationViewModel,
    player: VoicePlayerController,
    onPreviewPhoto: (String, ByteArray) -> Unit,
) {
    val isPhoto = item.kind.equals("photo", ignoreCase = true) || item.mediaType.startsWith("image/")
    val isVoice = item.kind.equals("voice", ignoreCase = true) || item.mediaType.startsWith("audio")
    val downloadKey = activityEvidenceDownloadKey(item.id)
    val scope = rememberCoroutineScope()

    LedgerCard(contentPadding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.kind.replaceFirstChar { c -> c.uppercaseChar() }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusChip(formatMediaSize(item.sizeBytes), tone = ChipTone.NEUTRAL)
        }
        item.capturedAt?.let { KeyValue("Captured", formatInstant(it)) }
        KeyValue("Format", item.mediaType.ifBlank { "Unknown" })
        Text("SHA-256: ${item.sha256}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)

        when {
            isPhoto -> PhotoControls(
                evidenceId = item.id,
                sha256 = item.sha256,
                metadataLine = null,
                state = state,
                onLoad = { viewModel.loadEvidenceMedia(item.id, item.sha256, item.activityId) },
                onPreviewPhoto = onPreviewPhoto,
            )
            isVoice -> VoiceControls(
                evidenceId = item.id,
                state = state,
                player = player,
                scope = scope,
                label = "Play recording",
                onLoadAudio = { viewModel.prepareVoiceEvidence(item.id, item.sha256, item.activityId) },
            )
        }

        SharedDownloadActionButtons(
            downloadKey = downloadKey,
            download = state.downloadedDocuments[downloadKey],
            busy = downloadKey in state.downloadsInProgress,
            feedback = state.documentFeedback[downloadKey],
            pendingOpenIds = state.pendingDocumentOpenIds,
            onDownload = { openAfter -> viewModel.downloadActivityEvidence(item, openAfter) },
            onOpenHandled = viewModel::onDocumentOpenHandled,
            onFeedback = viewModel::setDocumentFeedback,
            openButtonLabel = if (isPhoto) "Open original" else "Open file",
        )
    }
}

@Composable
private fun EvidenceViewBlock(
    evidence: EvidenceViewDto,
    state: VerificationUiState,
    viewModel: VerificationViewModel,
    player: VoicePlayerController,
    activityIdForScope: String?,
    onPreviewPhoto: (String, ByteArray) -> Unit,
) {
    val isPhoto = evidence.kind.equals("photo", ignoreCase = true) || evidence.mediaType.startsWith("image/")
    val isVoice = evidence.kind.equals("voice", ignoreCase = true) || evidence.mediaType.startsWith("audio") || evidence.transcription != null
    val scope = rememberCoroutineScope()

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (isPhoto) "Photo evidence" else if (isVoice) "Voice note" else evidence.kind,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(evidence.mediaType, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        evidence.capturedAt?.let { KeyValue("Captured at", formatInstant(it)) }
        if (evidence.latitude != null && evidence.longitude != null) {
            KeyValue("Evidence coordinates", String.format(Locale.US, "%.5f, %.5f", evidence.latitude, evidence.longitude))
        }

        when {
            isPhoto -> PhotoControls(
                evidenceId = evidence.id,
                sha256 = evidence.sha256,
                metadataLine = null,
                state = state,
                onLoad = { viewModel.loadEvidenceMedia(evidence.id, evidence.sha256, activityIdForScope) },
                onPreviewPhoto = onPreviewPhoto,
            )
            isVoice -> {
                VoiceControls(
                    evidenceId = evidence.id,
                    state = state,
                    player = player,
                    scope = scope,
                    label = "Play recording",
                    onLoadAudio = { viewModel.prepareVoiceEvidence(evidence.id, evidence.sha256, activityIdForScope) },
                )
                evidence.transcription?.takeIf { it.isNotBlank() }?.let { transcription ->
                    Text("Recorded transcription", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(transcription, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Text("SHA-256: ${evidence.sha256}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun PhotoControls(
    evidenceId: String,
    sha256: String,
    metadataLine: String?,
    state: VerificationUiState,
    onLoad: () -> Unit,
    onPreviewPhoto: (String, ByteArray) -> Unit,
) {
    var expanded by remember(evidenceId) { mutableStateOf(false) }
    val bytes = state.evidenceBytes[evidenceId]
    val loading = evidenceId in state.evidenceLoading

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(
            onClick = {
                if (bytes != null) expanded = !expanded else onLoad()
            },
            enabled = !loading,
            modifier = Modifier.height(48.dp),
        ) { Text(if (loading) "Loading photo…" else if (bytes != null && expanded) "Hide photo" else "View photo") }
        if (bytes != null) {
            TextButton(onClick = { onPreviewPhoto("Evidence photo", bytes) }, modifier = Modifier.height(48.dp)) {
                Text("Full screen")
            }
        }
    }
    if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

    when (state.evidenceHashStatus[evidenceId]) {
        HashVerification.MATCHED -> Text(
            "SHA-256 verified against recorded hash.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
        HashVerification.MISMATCH -> Text(
            "Hash mismatch: downloaded bytes do not match the recorded SHA-256 ($sha256). Treat this file as unverified.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            fontWeight = FontWeight.SemiBold,
        )
        HashVerification.NOT_RECORDED -> Text(
            "No expected SHA-256 recorded to verify this download against.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.tertiary,
        )
        null -> Unit
    }
    metadataLine?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }

    state.mediaErrors[evidenceId]?.let { message ->
        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = onLoad, enabled = !loading, modifier = Modifier.height(48.dp)) { Text("Retry photo download") }
    }

    if (expanded && bytes != null) {
        EvidencePhoto(bytes = bytes, description = "Evidence photo") { onPreviewPhoto("Evidence photo", bytes) }
    }
}

@Composable
internal fun EvidencePhoto(bytes: ByteArray, description: String, onPreview: () -> Unit) {
    val bitmap = remember(bytes) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = description,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .clip(MaterialTheme.shapes.small)
                .background(Color.White)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                .clickable(onClick = onPreview),
        )
        Text("Tap photo to view full screen.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Text("Downloaded bytes could not be decoded as a photo.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun VoiceControls(
    evidenceId: String,
    state: VerificationUiState,
    player: VoicePlayerController,
    scope: CoroutineScope,
    label: String,
    onLoadAudio: suspend () -> VoiceDownloadResult,
) {
    val isPlaying = player.playingId == evidenceId
    val isBusy = player.busyId == evidenceId
    Button(
        onClick = { player.toggle(scope, evidenceId, onLoadAudio) },
        enabled = player.busyId == null || isBusy,
        modifier = Modifier.height(48.dp),
    ) { Text(if (isBusy) "Preparing audio…" else if (isPlaying) "Stop" else label) }
    if (isPlaying) {
        Text("Playing voice recording…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
    when (state.evidenceHashStatus[evidenceId]) {
        HashVerification.MISMATCH -> Text(
            "Hash mismatch: this recording does not match its recorded SHA-256. Playback is unverified.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        HashVerification.MATCHED -> Text(
            "Audio SHA-256 verified.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
        else -> Unit
    }
    if (player.errorEvidenceId == evidenceId && player.playingId == null) {
        player.errorMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
    if (player.errorEvidenceId != evidenceId) {
        state.mediaErrors[evidenceId]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun NdviCorroborationCard(ndvi: ActivityNdviDto) {
    LedgerCard(contentPadding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Satellite NDVI corroboration", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusChip(ndvi.status, tone = stateTone(ndvi.status))
        }
        Text(
            "Vegetation signal from satellite imagery; not a direct seedling survival count.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ndvi.error?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        ndvi.observation?.let { NdviReadingSummary("Observation", it) }
        ndvi.baseline?.takeIf { it.id != ndvi.observation?.id }?.let { NdviReadingSummary("Baseline", it) }
        ndvi.latestPass?.let { NdviReadingSummary("Latest comparable pass", it) }
        if (ndvi.changeAbs != null || ndvi.changePct != null) {
            KeyValue("NDVI change", ndvi.changeAbs?.let { String.format(Locale.US, "%+.4f", it) } ?: "Not available")
            KeyValue("Relative change", ndvi.changePct?.let { String.format(Locale.US, "%+.2f%%", it) } ?: "Not available")
        }
    }
}

@Composable
private fun NdviReadingSummary(title: String, reading: ActivityNdviReadingDto) {
    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
    Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    KeyValue("Mean NDVI", reading.meanNdvi?.let { String.format(Locale.US, "%.4f", it) } ?: "Not measured")
    KeyValue("Acquired", reading.acquiredAt ?: "No acquisition date")
    KeyValue("Quality", reading.quality)
    KeyValue(
        "Adapter mode",
        if (reading.adapterMode == "sandbox") "Sandbox (synthetic, not live imagery)" else reading.adapterMode,
        valueColor = if (reading.adapterMode == "sandbox") MaterialTheme.colorScheme.tertiary else Color.Unspecified,
    )
    KeyValue("Cloud cover", reading.cloudPct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "Not measured")
}

private fun formatMediaSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
internal fun SharedDownloadActionButtons(
    downloadKey: String,
    download: SharedDownload?,
    busy: Boolean,
    feedback: String?,
    pendingOpenIds: Set<String>,
    onDownload: (openAfter: Boolean) -> Unit,
    onOpenHandled: (key: String, opened: Boolean, savedToDownloads: Boolean) -> Unit,
    onFeedback: (key: String, text: String) -> Unit,
    openButtonLabel: String = "Open",
) {
    val context = LocalContext.current
    LaunchedEffect(downloadKey, download, pendingOpenIds) {
        if (downloadKey in pendingOpenIds && download != null) {
            val opened = runCatching { context.openSharedFile(download) }.getOrDefault(false)
            onOpenHandled(downloadKey, opened, download.savedToDownloads)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (download == null) {
                Button(onClick = { onDownload(true) }, enabled = !busy, modifier = Modifier.height(48.dp)) {
                    Text(if (busy) "Downloading…" else openButtonLabel)
                }
                OutlinedButton(onClick = { onDownload(false) }, enabled = !busy, modifier = Modifier.height(48.dp)) {
                    Text("Download")
                }
            } else {
                Button(
                    onClick = {
                        val opened = runCatching { context.openSharedFile(download) }.getOrDefault(false)
                        if (!opened) {
                            val message = if (download.savedToDownloads) {
                                "Saved to Downloads — no installed viewer opened it"
                            } else {
                                "Saved to app storage — no installed viewer opened it"
                            }
                            onFeedback(downloadKey, message)
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.height(48.dp),
                ) { Text(openButtonLabel) }
                OutlinedButton(
                    onClick = {
                        val shared = runCatching { context.shareSharedFile(download) }.getOrDefault(false)
                        if (!shared) onFeedback(downloadKey, "No installed app could open the share sheet.")
                    },
                    modifier = Modifier.height(48.dp),
                ) { Text("Share") }
            }
        }
        feedback?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
