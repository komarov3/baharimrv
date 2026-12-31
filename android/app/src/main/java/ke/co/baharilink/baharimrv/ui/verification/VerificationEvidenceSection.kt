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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.graphics.BitmapFactory
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.ActivityEvidenceDto
import ke.co.baharilink.baharimrv.data.remote.ActivityNdviDto
import ke.co.baharilink.baharimrv.data.remote.ActivityNdviReadingDto
import ke.co.baharilink.baharimrv.data.remote.EvidenceViewDto
import ke.co.baharilink.baharimrv.data.remote.MonitoringRecordViewDto
import ke.co.baharilink.baharimrv.domain.HashVerification
import ke.co.baharilink.baharimrv.domain.SharedDownload
import ke.co.baharilink.baharimrv.domain.attestationBadgeText
import ke.co.baharilink.baharimrv.domain.coordinateSourceIsSatellite
import ke.co.baharilink.baharimrv.domain.verificationCoordinateSourceText
import ke.co.baharilink.baharimrv.domain.openSharedFile
import ke.co.baharilink.baharimrv.domain.shareSharedFile
import ke.co.baharilink.baharimrv.domain.survivalPercentLabel
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.domain.COORDINATE_FLAG_CAUTION
import ke.co.baharilink.baharimrv.domain.COORDINATE_FLAG_OK
import ke.co.baharilink.baharimrv.domain.plotCoordinateFlagChipLabelForParts
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.KeyValue
import ke.co.baharilink.baharimrv.ui.components.MicroLabel
import ke.co.baharilink.baharimrv.ui.components.SheetDefRow
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.groupThousands
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.stateTone
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.resolve
import ke.co.baharilink.baharimrv.ui.uiLiteral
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
    var errorMessage: UiText? by mutableStateOf(null)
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
                VoiceDownloadResult(error = error.message?.let { uiLiteral(it) } ?: UiText(R.string.ver_err_audio_download_failed))
            }
            val file = result.file
            if (file == null) {
                if (busyId == evidenceId) busyId = null
                errorEvidenceId = evidenceId
                errorMessage = result.error ?: UiText(R.string.ver_err_audio_not_downloaded)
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
                    errorMessage = UiText(R.string.ver_err_audio_format)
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
                errorMessage = error.message
                    ?.let { UiText(R.string.ver_err_audio_playback, listOf(it)) }
                    ?: UiText(R.string.ver_err_audio_playback_unknown)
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

    MicroLabel(stringResource(R.string.ver_micro_evidence))

    if (state.detailLoading) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }

    // The partial failure is a notice row with its own retry, not a card equal to the evidence it qualifies.
    state.detailError?.let { errorLines ->
        Column(
            modifier = Modifier.fillMaxWidth().sheetRow(divider = false),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 4.dp).size(7.dp).background(MaterialTheme.colorScheme.error, CircleShape))
                Text(
                    stringResource(R.string.ver_partial_fail_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(errorLines.map { it.resolve() }.joinToString("\n"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = viewModel::loadEvidenceDetail, enabled = !state.detailLoading, modifier = Modifier.height(48.dp)) {
                Text(if (state.detailLoading) stringResource(R.string.ver_action_retrying) else stringResource(R.string.ver_action_retry_evidence))
            }
        }
    }

    // Evidence summary: the counts that decide a review sit above the records, not inside a card below them.
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MicroLabel(stringResource(R.string.ver_micro_evidence_summary))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusChip(
                stringResource(
                    if (records.size == 1) R.string.ver_chip_record_one else R.string.ver_chip_record_other,
                    groupThousands(records.size.toString()),
                ),
                tone = ChipTone.NEUTRAL,
            )
            StatusChip(
                stringResource(R.string.ver_chip_signed, groupThousands(signedCount.toString())),
                tone = if (signedCount > 0 && unsignedCount == 0) ChipTone.POSITIVE else ChipTone.NEUTRAL,
            )
            if (unsignedCount > 0) {
                StatusChip(stringResource(R.string.ver_chip_unsigned, groupThousands(unsignedCount.toString())), tone = ChipTone.WARNING)
            }
        }
        if (unsignedCount > 0) {
            Text(
                stringResource(R.string.ver_warn_unsigned, unsignedCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (lowAccuracyCount > 0 || nonSatelliteCount > 0) {
            Text(
                listOfNotNull(
                    if (lowAccuracyCount > 0) stringResource(R.string.ver_low_accuracy_count, lowAccuracyCount) else null,
                    if (nonSatelliteCount > 0) stringResource(R.string.ver_non_satellite_count, nonSatelliteCount) else null,
                ).joinToString(" • "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        state.detail?.let { detail ->
            Text(
                stringResource(
                    R.string.ver_activity_line,
                    detail.title?.takeIf { t -> t.isNotBlank() } ?: detail.activityType,
                    detail.status,
                    detail.methodologyVersion ?: stringResource(R.string.ver_doc_version_unspecified),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (records.isEmpty() && !state.detailLoading) {
        EmptyState(
            stringResource(R.string.ver_empty_records),
            stringResource(R.string.ver_empty_records_detail),
        )
    } else if (records.isNotEmpty()) {
        GroupSheet {
            records.forEachIndexed { index, record ->
                MonitoringRecordRow(
                    record = record,
                    index = index,
                    divider = index > 0,
                    state = state,
                    viewModel = viewModel,
                    player = player,
                    highlighted = state.highlightedRecordId != null && state.highlightedRecordId == record.id,
                    onPreviewPhoto = { label, bytes -> fullScreenPhoto = label to bytes },
                )
            }
        }
    }

    val activityEvidence = state.detail?.activityEvidence.orEmpty()
    if (activityEvidence.isNotEmpty()) {
        MicroLabel(stringResource(R.string.ver_micro_activity_evidence, activityEvidence.size))
        GroupSheet {
            activityEvidence.forEachIndexed { index, item ->
                ActivityEvidenceRow(
                    item = item,
                    divider = index > 0,
                    state = state,
                    viewModel = viewModel,
                    player = player,
                    onPreviewPhoto = { label, bytes -> fullScreenPhoto = label to bytes },
                )
            }
        }
    }

    state.detail?.ndvi?.let { ndvi ->
        NdviCorroborationCard(ndvi)
    }

    state.detail?.measurements?.takeIf { it.isNotEmpty() }?.let { measurements ->
        MicroLabel(stringResource(R.string.ver_micro_measurements))
        GroupSheet {
            measurements.entries.sortedBy { it.key }.forEachIndexed { index, entry ->
                SheetDefRow(entry.key.replace('_', ' '), entry.value, divider = index > 0)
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
                    ) { Text(stringResource(R.string.market_close), color = Color.White) }
                }
            }
        }
    }
}

@Composable
private fun MonitoringRecordRow(
    record: MonitoringRecordViewDto,
    index: Int,
    divider: Boolean,
    state: VerificationUiState,
    viewModel: VerificationViewModel,
    player: VoicePlayerController,
    highlighted: Boolean,
    onPreviewPhoto: (String, ByteArray) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .sheetRow(divider)
            .background(
                if (highlighted) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else Color.Transparent,
                MaterialTheme.shapes.extraSmall,
            ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.ver_monitoring_record_n, index + 1), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusChip(
                text = attestationBadgeText(record.signed).resolve(),
                tone = if (record.signed) ChipTone.POSITIVE else ChipTone.WARNING,
            )
        }
        if (!record.signed) {
            Text(
                stringResource(R.string.ver_unsigned_record_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        record.monitorId?.let { KeyValue(stringResource(R.string.ver_field_monitor), it, monospace = true) }
        record.id?.let { KeyValue(stringResource(R.string.ver_field_record_id), it, monospace = true) }
        KeyValue(
            stringResource(R.string.ver_field_alive_planted),
            "${groupThousands(record.aliveCount.toString())} / ${groupThousands(record.plantedCount.toString())}",
            monospace = true,
        )
        KeyValue(stringResource(R.string.ver_field_survival), survivalPercentLabel(record.aliveCount, record.plantedCount), monospace = true)
        KeyValue(
            stringResource(R.string.ver_field_avg_height),
            record.averageHeightMetres.takeIf { it.isNotBlank() }?.let { "${groupThousands(it)} m" } ?: stringResource(R.string.plant_value_not_recorded_title),
            monospace = true,
        )
        KeyValue(stringResource(R.string.ver_field_species), record.species.ifBlank { stringResource(R.string.plant_value_not_recorded_title) })
        KeyValue(stringResource(R.string.proj_field_methodology_version), record.methodologyVersion.ifBlank { stringResource(R.string.plant_value_unspecified) })
        KeyValue(stringResource(R.string.ver_field_device_timestamp), formatInstant(record.deviceTimestamp))
        KeyValue(stringResource(R.string.ver_field_server_receipt), formatInstant(record.serverReceiptTime))
        KeyValue(stringResource(R.string.plant_label_gps_accuracy), String.format(Locale.US, "±%.1f m", record.gpsAccuracyMeters), monospace = true)
        if (record.lowAccuracy) {
            StatusChip(stringResource(R.string.ver_chip_low_gps), tone = ChipTone.WARNING)
        }
        KeyValue(stringResource(R.string.ver_field_coordinates), String.format(Locale.US, "%.5f, %.5f", record.latitude, record.longitude), monospace = true)
        KeyValue(
            stringResource(R.string.ver_field_coordinate_source),
            verificationCoordinateSourceText(record.coordinateSource).resolve(),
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
            Text(stringResource(R.string.plant_label_observations), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(observations, style = MaterialTheme.typography.bodyMedium)
        }
        record.attestationStatement?.takeIf { it.isNotBlank() }?.let { statement ->
            Text(stringResource(R.string.ver_field_attestation), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(statement, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }

        if (record.evidence.isEmpty()) {
            Text(stringResource(R.string.ver_no_evidence_files), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            MicroLabel(stringResource(R.string.ver_micro_evidence_files, record.evidence.size))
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
private fun ActivityEvidenceRow(
    item: ActivityEvidenceDto,
    divider: Boolean,
    state: VerificationUiState,
    viewModel: VerificationViewModel,
    player: VoicePlayerController,
    onPreviewPhoto: (String, ByteArray) -> Unit,
) {
    val isPhoto = item.kind.equals("photo", ignoreCase = true) || item.mediaType.startsWith("image/")
    val isVoice = item.kind.equals("voice", ignoreCase = true) || item.mediaType.startsWith("audio")
    val downloadKey = activityEvidenceDownloadKey(item.id)
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxWidth().sheetRow(divider),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.kind.replaceFirstChar { c -> c.uppercaseChar() }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusChip(formatMediaSize(item.sizeBytes).resolve(), tone = ChipTone.NEUTRAL)
        }
        item.capturedAt?.let { KeyValue(stringResource(R.string.ver_field_captured), formatInstant(it)) }
        KeyValue(stringResource(R.string.ver_field_format), item.mediaType.ifBlank { stringResource(R.string.ver_value_unknown) })
        Text(stringResource(R.string.ver_sha256_line, item.sha256), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)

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
                label = stringResource(R.string.ver_action_play_recording),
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
            openButtonLabel = if (isPhoto) stringResource(R.string.ver_action_open_original) else stringResource(R.string.ver_action_open_file),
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
                if (isPhoto) stringResource(R.string.ver_kind_photo) else if (isVoice) stringResource(R.string.ver_kind_voice) else evidence.kind,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(evidence.mediaType, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        evidence.capturedAt?.let { KeyValue(stringResource(R.string.ver_field_captured_at), formatInstant(it)) }
        if (evidence.latitude != null && evidence.longitude != null) {
            KeyValue(stringResource(R.string.ver_field_evidence_coordinates), String.format(Locale.US, "%.5f, %.5f", evidence.latitude, evidence.longitude))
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
                    label = stringResource(R.string.ver_action_play_recording),
                    onLoadAudio = { viewModel.prepareVoiceEvidence(evidence.id, evidence.sha256, activityIdForScope) },
                )
                evidence.transcription?.takeIf { it.isNotBlank() }?.let { transcription ->
                    Text(stringResource(R.string.ver_field_transcription), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(transcription, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Text(stringResource(R.string.ver_sha256_line, evidence.sha256), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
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
    val photoLabel = stringResource(R.string.ver_evidence_photo)

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(
            onClick = {
                if (bytes != null) expanded = !expanded else onLoad()
            },
            enabled = !loading,
            modifier = Modifier.height(48.dp),
        ) { Text(if (loading) stringResource(R.string.ver_loading_photo) else if (bytes != null && expanded) stringResource(R.string.ver_hide_photo) else stringResource(R.string.ver_view_photo)) }
        if (bytes != null) {
            TextButton(onClick = { onPreviewPhoto(photoLabel, bytes) }, modifier = Modifier.height(48.dp)) {
                Text(stringResource(R.string.ver_action_full_screen))
            }
        }
    }
    if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

    when (state.evidenceHashStatus[evidenceId]) {
        HashVerification.MATCHED -> Text(
            stringResource(R.string.ver_sha256_verified),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
        HashVerification.MISMATCH -> Text(
            stringResource(R.string.ver_hash_mismatch_file, sha256),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            fontWeight = FontWeight.SemiBold,
        )
        HashVerification.NOT_RECORDED -> Text(
            stringResource(R.string.ver_hash_not_recorded),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.tertiary,
        )
        null -> Unit
    }
    metadataLine?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }

    state.mediaErrors[evidenceId]?.let { message ->
        Text(message.resolve(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = onLoad, enabled = !loading, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.ver_action_retry_photo)) }
    }

    if (expanded && bytes != null) {
        EvidencePhoto(bytes = bytes, description = photoLabel) { onPreviewPhoto(photoLabel, bytes) }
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
        Text(stringResource(R.string.ver_tap_photo_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Text(stringResource(R.string.ver_photo_decode_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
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
    ) { Text(if (isBusy) stringResource(R.string.ver_preparing_audio) else if (isPlaying) stringResource(R.string.ver_action_stop) else label) }
    if (isPlaying) {
        Text(stringResource(R.string.ver_playing_audio), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
    when (state.evidenceHashStatus[evidenceId]) {
        HashVerification.MISMATCH -> Text(
            stringResource(R.string.ver_hash_mismatch_audio),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        HashVerification.MATCHED -> Text(
            stringResource(R.string.ver_audio_sha256_verified),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
        else -> Unit
    }
    if (player.errorEvidenceId == evidenceId && player.playingId == null) {
        player.errorMessage?.let { Text(it.resolve(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
    if (player.errorEvidenceId != evidenceId) {
        state.mediaErrors[evidenceId]?.let { Text(it.resolve(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun NdviCorroborationCard(ndvi: ActivityNdviDto) {
    GroupSheet {
        Column(
            modifier = Modifier.fillMaxWidth().sheetRow(divider = false),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.ver_ndvi_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                StatusChip(ndvi.status, tone = stateTone(ndvi.status))
            }
            // The disclaimer is anchored to the figure it qualifies, immediately under the title.
            Text(
                stringResource(R.string.ver_ndvi_disclaimer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ndvi.error?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
        ndvi.observation?.let { NdviReadingSummary(stringResource(R.string.ver_ndvi_observation), it, divider = true) }
        ndvi.baseline?.takeIf { it.id != ndvi.observation?.id }?.let { NdviReadingSummary(stringResource(R.string.ver_ndvi_baseline), it, divider = true) }
        ndvi.latestPass?.let { NdviReadingSummary(stringResource(R.string.ver_ndvi_latest_pass), it, divider = true) }
        if (ndvi.changeAbs != null || ndvi.changePct != null) {
            Column(modifier = Modifier.fillMaxWidth().sheetRow(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                KeyValue(stringResource(R.string.satellite_change_title), ndvi.changeAbs?.let { String.format(Locale.US, "%+.4f", it) } ?: stringResource(R.string.ndvi_value_not_available), monospace = true)
                KeyValue(stringResource(R.string.ver_ndvi_relative_change), ndvi.changePct?.let { String.format(Locale.US, "%+.2f%%", it) } ?: stringResource(R.string.ndvi_value_not_available), monospace = true)
            }
        }
    }
}

@Composable
private fun NdviReadingSummary(title: String, reading: ActivityNdviReadingDto, divider: Boolean) {
    Column(
        modifier = Modifier.fillMaxWidth().sheetRow(divider),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        KeyValue(stringResource(R.string.satellite_change_mean_ndvi), reading.meanNdvi?.let { String.format(Locale.US, "%.4f", it) } ?: stringResource(R.string.plant_value_not_measured), monospace = true)
        KeyValue(stringResource(R.string.ver_ndvi_acquired), reading.acquiredAt ?: stringResource(R.string.ver_ndvi_no_date))
        KeyValue(stringResource(R.string.ver_ndvi_quality), reading.quality)
        KeyValue(
            stringResource(R.string.ver_ndvi_adapter_mode),
            if (reading.adapterMode == "sandbox") stringResource(R.string.ver_ndvi_sandbox) else reading.adapterMode,
            valueColor = if (reading.adapterMode == "sandbox") MaterialTheme.colorScheme.tertiary else Color.Unspecified,
        )
        KeyValue(stringResource(R.string.ver_ndvi_cloud), reading.cloudPct?.let { String.format(Locale.US, "%.1f%%", it) } ?: stringResource(R.string.plant_value_not_measured), monospace = true)
    }
}

private fun formatMediaSize(bytes: Long): UiText = when {
    bytes >= 1024L * 1024L ->
        UiText(R.string.plant_size_mb, listOf(String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0))))
    bytes >= 1024L -> UiText(R.string.ver_size_kb, listOf(String.format(Locale.US, "%.0f", bytes / 1024.0)))
    else -> UiText(R.string.ver_size_bytes, listOf(bytes))
}

@Composable
internal fun SharedDownloadActionButtons(
    downloadKey: String,
    download: SharedDownload?,
    busy: Boolean,
    feedback: UiText?,
    pendingOpenIds: Set<String>,
    onDownload: (openAfter: Boolean) -> Unit,
    onOpenHandled: (key: String, opened: Boolean, savedToDownloads: Boolean) -> Unit,
    onFeedback: (key: String, text: UiText) -> Unit,
    openButtonLabel: String = stringResource(R.string.market_action_open),
) {
    val context = LocalContext.current
    val shareFailedMessage = UiText(R.string.ver_feedback_no_share_app)
    val savedToDownloadsMessage = UiText(R.string.ver_feedback_saved_downloads)
    val savedToAppStorageMessage = UiText(R.string.ver_feedback_saved_app_storage)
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
                    Text(if (busy) stringResource(R.string.ver_action_downloading) else openButtonLabel)
                }
                OutlinedButton(onClick = { onDownload(false) }, enabled = !busy, modifier = Modifier.height(48.dp)) {
                    Text(stringResource(R.string.ver_action_download))
                }
            } else {
                Button(
                    onClick = {
                        val opened = runCatching { context.openSharedFile(download) }.getOrDefault(false)
                        if (!opened) {
                            val message = if (download.savedToDownloads) {
                                savedToDownloadsMessage
                            } else {
                                savedToAppStorageMessage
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
                        if (!shared) onFeedback(downloadKey, shareFailedMessage)
                    },
                    modifier = Modifier.height(48.dp),
                ) { Text(stringResource(R.string.market_action_share)) }
            }
        }
        feedback?.let {
            Text(it.resolve(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
