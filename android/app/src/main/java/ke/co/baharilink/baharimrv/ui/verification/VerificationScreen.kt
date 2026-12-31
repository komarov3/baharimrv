package ke.co.baharilink.baharimrv.ui.verification

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.DocumentDto
import ke.co.baharilink.baharimrv.data.remote.ProvenanceDto
import ke.co.baharilink.baharimrv.data.remote.ProvenanceEventDto
import ke.co.baharilink.baharimrv.data.remote.VerificationStageDto
import ke.co.baharilink.baharimrv.domain.EvidenceReferenceTarget
import ke.co.baharilink.baharimrv.domain.isReportDocumentKind
import ke.co.baharilink.baharimrv.domain.mergeDocuments
import ke.co.baharilink.baharimrv.domain.resolveStageEvidenceReference
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.ContextHeader
import ke.co.baharilink.baharimrv.ui.components.Disclosure
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.MicroLabel
import ke.co.baharilink.baharimrv.ui.components.SkeletonCard
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.StatusDot
import ke.co.baharilink.baharimrv.ui.components.chainNetworkLabel
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.stateTone
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.resolve

@Composable
fun VerificationScreen(
    onBack: () -> Unit,
    onOpenQueue: () -> Unit = {},
    viewModel: VerificationViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            ContextHeader(
                title = stringResource(R.string.ver_title),
                subtitle = if (state.activityId.isBlank()) {
                    stringResource(R.string.ver_subtitle_lookup)
                } else {
                    stringResource(R.string.queue_row_activity, state.activityId)
                },
                leading = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                trailing = {
                    if (state.activityId.isNotBlank()) {
                        TextButton(onClick = onOpenQueue, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.ver_action_all_requests)) }
                    }
                },
            )
        }

        if (state.activityId.isBlank()) {
            // ── one notice region, the queue entry point, then the two lookups ────
            val queueNotices = buildList<Pair<UiText, ChipTone>> {
                state.error?.let { add(it to ChipTone.ERROR) }
            }
            if (queueNotices.isNotEmpty()) {
                item {
                    GroupSheet {
                        queueNotices.forEachIndexed { index, notice ->
                            NoticeRow(notice.first.resolve(), notice.second, divider = index > 0)
                        }
                    }
                }
            }
            // The queue itself lives on its own destination; this screen never doubles as it.
            item { QueueEntryRow(onOpenQueue) }
            item { ActivityLookup(state, viewModel) }
            item { PublicProofLookupCard() }
        } else {
            val activityNotices = buildList<Pair<UiText, ChipTone>> {
                state.message?.let { add(it to ChipTone.POSITIVE) }
                state.error?.let { add(it to ChipTone.ERROR) }
            }
            if (activityNotices.isNotEmpty()) {
                item {
                    GroupSheet {
                        activityNotices.forEachIndexed { index, notice ->
                            NoticeRow(notice.first.resolve(), notice.second, divider = index > 0)
                        }
                    }
                }
            }
            when (val provenance = state.provenance) {
                LoadState.Loading -> {
                    item { SkeletonCard(lines = 4) }
                    if (state.detail != null || state.detailLoading || state.detailError != null) {
                        item { VerificationEvidenceSection(state, viewModel) }
                    }
                }
                is LoadState.Error -> {
                    item { ErrorState(provenance.text, viewModel::load) }
                    item { VerificationEvidenceSection(state, viewModel) }
                }
                is LoadState.Success -> item { ProvenanceContent(provenance.data, state, viewModel) }
                null -> item {
                    EmptyState(
                        stringResource(R.string.ver_empty_activity),
                        stringResource(R.string.ver_empty_activity_detail),
                    )
                }
            }
        }
    }
}

@Composable
private fun ActivityLookup(state: VerificationUiState, viewModel: VerificationViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MicroLabel(stringResource(R.string.ver_micro_load_activity))
        Text(
            stringResource(R.string.ver_activity_lookup_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = state.lookupInput,
            onValueChange = viewModel::updateLookupInput,
            label = { Text(stringResource(R.string.plant_row_activity_id)) },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = viewModel::submitLookup, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text(stringResource(R.string.ver_action_load_timeline)) }
    }
}

/**
 * The route to the verifier's own queue. This screen holds no queue state of its own, so it says where
 * the list lives instead of rendering a second, divergent copy of it.
 */
@Composable
private fun QueueEntryRow(onOpenQueue: () -> Unit) {
    GroupSheet {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .clickable(role = Role.Button, onClick = onOpenQueue)
                .sheetRow(divider = false),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.ver_queue_entry_title), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    stringResource(R.string.ver_queue_entry_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ProvenanceContent(
    provenance: ProvenanceDto,
    state: VerificationUiState,
    viewModel: VerificationViewModel,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                provenance.activity.projectName,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            StatusChip(provenance.activity.status, tone = stateTone(provenance.activity.status))
        }
        // The screen's thesis sits under the header, not inside a card below the fold.
        Text(
            stringResource(R.string.ver_thesis),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        VerificationEvidenceSection(state, viewModel)

        MicroLabel(stringResource(R.string.ver_micro_pipeline))
        if (provenance.stages.isEmpty()) {
            EmptyState(
                stringResource(R.string.ver_empty_stages),
                stringResource(R.string.ver_empty_stages_detail),
            )
        } else {
            GroupSheet {
                provenance.stages.forEachIndexed { index, stage ->
                    StageStep(
                        stage = stage,
                        divider = index > 0,
                        state = state,
                        viewModel = viewModel,
                        provenanceDocuments = provenance.documents,
                    )
                }
            }
        }

        val allDocuments = mergeDocuments(state.documents, provenance.documents)
        var showAllDocuments by remember(state.activityId) { mutableStateOf(false) }
        val reportDocuments = allDocuments.filter { isReportDocumentKind(it.kind) }
        val documentsToShow = when {
            showAllDocuments || reportDocuments.isEmpty() -> allDocuments
            else -> reportDocuments
        }

        MicroLabel(
            if (documentsToShow.size != allDocuments.size) {
                stringResource(R.string.ver_documents_count_filtered, documentsToShow.size, allDocuments.size)
            } else {
                stringResource(R.string.ver_documents_count, allDocuments.size)
            },
        )
        if (allDocuments.isEmpty()) {
            Text(
                stringResource(R.string.ver_documents_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            GroupSheet {
                documentsToShow.forEachIndexed { index, document ->
                    DocumentRow(document, state, viewModel, divider = index > 0)
                }
                if (reportDocuments.isNotEmpty() && reportDocuments.size < allDocuments.size) {
                    TextButton(
                        onClick = { showAllDocuments = !showAllDocuments },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).sheetRow(),
                    ) {
                        Text(
                            if (showAllDocuments) {
                                stringResource(R.string.ver_action_show_reports_only)
                            } else {
                                stringResource(R.string.ver_action_show_all_documents, allDocuments.size)
                            },
                        )
                    }
                }
            }
        }

        // Row 9: the decision is a named section, always open, never buried in a disclosure.
        if (state.requestId != null) {
            MicroLabel(stringResource(R.string.ver_micro_decision))
            if (state.isVerifier) DecisionPanel(state, viewModel) else NotAVerifierNotice()
        }

        Disclosure(title = stringResource(R.string.ver_disclosure_activity_actions)) { ActivityActions(state, viewModel) }
        Disclosure(title = stringResource(R.string.ver_disclosure_provenance_timeline, provenance.events.size)) {
            if (provenance.events.isEmpty()) {
                Text(
                    stringResource(R.string.ver_events_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                GroupSheet {
                    provenance.events.forEachIndexed { index, event -> EventRow(event, divider = index > 0) }
                }
            }
        }
        Disclosure(title = stringResource(R.string.ver_disclosure_proof)) { ProofPanel(state, viewModel) }
        Disclosure(title = stringResource(R.string.ver_disclosure_verify_another)) {
            PublicProofLookupCard()
        }
    }
}

/**
 * The proof-timeline row: tone marker, title with its time on the right, then the actor / status /
 * chain-reference lines. Same primitives and same tone rule ([stateTone]) on every stage and event, so
 * the pipeline and the provenance log read as one list rather than two bespoke shapes.
 */
@Composable
private fun TimelineRow(
    tone: ChipTone,
    title: String,
    time: String,
    divider: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val marker = when (tone) {
        ChipTone.POSITIVE -> MaterialTheme.colorScheme.primary
        ChipTone.WARNING -> MaterialTheme.colorScheme.tertiary
        ChipTone.ERROR -> MaterialTheme.colorScheme.error
        ChipTone.NEUTRAL -> MaterialTheme.colorScheme.outline
    }
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min).sheetRow(divider),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(2.dp))
                .background(marker),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    time,
                    style = MaterialTheme.typography.bodySmall.merge(TabularFigures),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            content()
        }
    }
}

/** Pipeline stage as a proof-timeline row (row 8): actor / time / status / evidence references. */
@Composable
private fun StageStep(
    stage: VerificationStageDto,
    divider: Boolean,
    state: VerificationUiState,
    viewModel: VerificationViewModel,
    provenanceDocuments: List<DocumentDto>,
) {
    val tone = stateTone(stage.status)
    val allDocuments = remember(state.documents, provenanceDocuments) { mergeDocuments(state.documents, provenanceDocuments) }
    val activityEvidence = state.detail?.activityEvidence.orEmpty()
    TimelineRow(
        tone = tone,
        title = stage.label,
        time = formatInstant(stage.timestamp),
        divider = divider,
    ) {
        Text(
            stage.owner?.let { stringResource(R.string.ver_stage_owner, it) }
                ?: stringResource(R.string.ver_stage_owner_unassigned),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        StatusDot(stage.status, tone = tone)
        stage.exception?.let {
            Text(stringResource(R.string.ver_stage_exception, it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        stage.nextAction?.let {
            Text(stringResource(R.string.ver_stage_next_action, it), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
        }
        if (stage.evidenceReferences.isNotEmpty()) {
            Disclosure(title = stringResource(R.string.ver_stage_evidence_count, stage.evidenceReferences.size), bordered = false) {
                stage.evidenceReferences.forEach { reference ->
                    val target = resolveStageEvidenceReference(reference, allDocuments, state.monitoringRecords, activityEvidence)
                    StageEvidenceReferenceRow(target, state, viewModel)
                }
            }
        }
    }
}

@Composable
private fun StageEvidenceReferenceRow(
    target: EvidenceReferenceTarget,
    state: VerificationUiState,
    viewModel: VerificationViewModel,
) {
    when (target) {
        is EvidenceReferenceTarget.DocumentTarget -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                Text(stringResource(R.string.ver_matched_document), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                DocumentRow(target.document, state, viewModel, divider = false)
            }
        }
        is EvidenceReferenceTarget.RecordTarget -> {
            val selected = state.highlightedRecordId == target.recordId
            Surface(
                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).clickable { viewModel.focusRecord(target.recordId) },
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(target.label.resolve(), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                    Text(
                        if (selected) stringResource(R.string.ver_ref_selected) else stringResource(R.string.ver_ref_tap_to_highlight),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(stringResource(R.string.ver_ref_id, target.recordId.take(16)), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        is EvidenceReferenceTarget.MediaTarget -> {
            val scopeActivityId = if (target.isActivityEvidence) (target.activityId ?: state.activityId) else null
            val isLoading = target.evidenceId in state.evidenceLoading
            val bytes = state.evidenceBytes[target.evidenceId]
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !isLoading) {
                        viewModel.loadEvidenceMedia(target.evidenceId, target.sha256, scopeActivityId)
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(target.label.resolve(), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text(
                        if (isLoading) stringResource(R.string.ver_action_loading)
                        else if (bytes != null) stringResource(R.string.ver_action_reload)
                        else stringResource(R.string.ver_action_load),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (isLoading) Text(stringResource(R.string.ver_downloading_media), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                state.mediaErrors[target.evidenceId]?.let {
                    Text(it.resolve(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { viewModel.loadEvidenceMedia(target.evidenceId, target.sha256, scopeActivityId) }, enabled = !isLoading) {
                        Text(stringResource(R.string.ver_action_retry_download))
                    }
                }
                if (bytes != null) {
                    when (state.evidenceHashStatus[target.evidenceId]) {
                        ke.co.baharilink.baharimrv.domain.HashVerification.MISMATCH -> Text(
                            stringResource(R.string.ver_hash_mismatch_media),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold,
                        )
                        ke.co.baharilink.baharimrv.domain.HashVerification.MATCHED -> Text(
                            stringResource(R.string.ver_sha256_verified),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        else -> Unit
                    }
                    val isImage = target.mediaType?.startsWith("image/") == true || target.mediaType == null
                    if (isImage) {
                        var fullScreen by remember(target.evidenceId) { mutableStateOf(false) }
                        EvidencePhoto(bytes = bytes, description = target.label.resolve(), onPreview = { fullScreen = true })
                        if (fullScreen) {
                            androidx.compose.ui.window.Dialog(
                                onDismissRequest = { fullScreen = false },
                                properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
                            ) {
                                androidx.compose.material3.Surface(modifier = Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color.Black) {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        val bmp = remember(bytes) {
                                            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                        }
                                        if (bmp != null) {
                                            Image(
                                                bitmap = bmp,
                                                contentDescription = target.label.resolve(),
                                                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                        TextButton(onClick = { fullScreen = false }, modifier = Modifier.align(Alignment.TopEnd).padding(16.dp)) {
                                            Text(stringResource(R.string.market_close), color = androidx.compose.ui.graphics.Color.White)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Text(stringResource(R.string.ver_media_downloaded, bytes.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        is EvidenceReferenceTarget.UnlinkedTarget -> {
            Column(modifier = Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(target.label.resolve(), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.ver_no_direct_link), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DocumentRow(
    document: DocumentDto,
    state: VerificationUiState,
    viewModel: VerificationViewModel,
    divider: Boolean,
) {
    val tone = stateTone(document.status)
    Column(
        modifier = Modifier.fillMaxWidth().sheetRow(divider),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                document.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            StatusChip(document.status, tone = tone)
        }
        val kind = document.kind?.takeIf { it.isNotBlank() }?.let { "$it • " }.orEmpty()
        Text(
            stringResource(
                R.string.ver_doc_meta_line,
                kind,
                document.version ?: stringResource(R.string.ver_doc_version_unspecified),
                formatInstant(document.updatedAt),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SharedDownloadActionButtons(
            downloadKey = document.id,
            download = state.downloadedDocuments[document.id],
            busy = document.id in state.downloadsInProgress,
            feedback = state.documentFeedback[document.id],
            pendingOpenIds = state.pendingDocumentOpenIds,
            onDownload = { openAfter -> viewModel.downloadDocument(document, openAfter) },
            onOpenHandled = viewModel::onDocumentOpenHandled,
            onFeedback = viewModel::setDocumentFeedback,
            openButtonLabel = stringResource(R.string.market_action_open),
        )
    }
}

@Composable
private fun ActivityActions(state: VerificationUiState, viewModel: VerificationViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = state.disputeReason,
            onValueChange = { value -> viewModel.update { it.copy(disputeReason = value) } },
            label = { Text(stringResource(R.string.ver_field_contested)) },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = viewModel::dispute,
                enabled = !state.working && state.disputeReason.isNotBlank(),
                modifier = Modifier.weight(1f).height(48.dp),
            ) { Text(stringResource(R.string.ver_action_dispute)) }
            OutlinedButton(
                onClick = viewModel::retryAnchor,
                enabled = !state.working,
                modifier = Modifier.weight(1f).height(48.dp),
            ) { Text(stringResource(R.string.ver_action_retry_anchor)) }
        }
        Button(onClick = viewModel::markAchieved, enabled = !state.working, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text(stringResource(R.string.ver_action_mark_achieved))
        }
        Text(
            stringResource(R.string.ver_mark_achieved_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EventRow(event: ProvenanceEventDto, divider: Boolean) {
    TimelineRow(
        tone = stateTone(event.status),
        title = event.type.replace('_', ' '),
        time = formatInstant(event.timestamp),
        divider = divider,
    ) {
        StatusDot(event.status, tone = stateTone(event.status))
        Text(
            stringResource(R.string.ver_event_actor, event.actor, event.version),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        event.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text(
            stringResource(
                R.string.ver_event_reference,
                event.chainReference ?: stringResource(R.string.ver_event_not_anchored),
                chainNetworkLabel(event.network),
            ),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
        event.commitment?.let {
            Text(
                stringResource(R.string.ver_event_commitment, it),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
        event.explorerUrl?.let {
            Text(
                stringResource(R.string.ver_event_explorer, it),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun ProofPanel(state: VerificationUiState, viewModel: VerificationViewModel) {
    when (val proofs = state.proofs) {
        LoadState.Loading -> SkeletonCard(lines = 2)
        is LoadState.Error -> ErrorState(proofs.text, viewModel::load)
        is LoadState.Success -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (proofs.data.isEmpty()) {
                EmptyState(
                    stringResource(R.string.ver_empty_proof),
                    stringResource(R.string.ver_empty_proof_detail),
                )
            }
            proofs.data.forEach { proof -> VerifiableProofCard(proof, state, viewModel) }
            Button(
                onClick = viewModel::generateProof,
                enabled = !state.working && state.achievementId != null,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text(if (state.working) stringResource(R.string.cred_btn_working) else stringResource(R.string.ver_action_generate_proof)) }
        }
        null -> Text(
            stringResource(R.string.ver_proofs_not_loaded),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A decision needs an active independent verifier identity, which the server re-checks on submit. */
@Composable
private fun NotAVerifierNotice() {
    GroupSheet {
        Column(modifier = Modifier.fillMaxWidth().sheetRow(divider = false)) {
            Text(
                stringResource(R.string.ver_not_verifier_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.ver_not_verifier_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DecisionPanel(state: VerificationUiState, viewModel: VerificationViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            stringResource(R.string.ver_decision_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DecisionSegments(selected = state.decision, viewModel = viewModel)
        OutlinedTextField(
            value = state.methodologyVersion,
            onValueChange = { value -> viewModel.update { it.copy(methodologyVersion = value) } },
            label = { Text(stringResource(R.string.ver_field_methodology_applied)) },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.notes,
            onValueChange = { value -> viewModel.update { it.copy(notes = value) } },
            label = { Text(stringResource(R.string.ver_field_rationale)) },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.password,
            onValueChange = { value -> viewModel.update { it.copy(password = value) } },
            label = { Text(stringResource(R.string.prof_heading_confirmation_password)) },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.decisionStepUpError) {
            Surface(
                color = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    stringResource(R.string.ver_stepup_error),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }
        Button(
            onClick = viewModel::submitDecision,
            enabled = !state.working && state.decision.isNotBlank() && state.password.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) { Text(if (state.working) stringResource(R.string.ver_action_recording) else stringResource(R.string.ver_action_record_decision)) }
    }
}

/**
 * The three decisions are mutually exclusive and each one regenerates the idempotency key, so they read as one
 * segmented control rather than three independent chips. The values sent to the server are unchanged.
 */
@Composable
private fun DecisionSegments(selected: String, viewModel: VerificationViewModel) {
    val segmentsShape = RoundedCornerShape(10.dp)
    val options = listOf(
        "approve" to R.string.onboarding_decision_approve,
        "request_corrections" to R.string.ver_decision_corrections,
        "reject" to R.string.ver_decision_reject,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(segmentsShape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, segmentsShape)
            .background(MaterialTheme.colorScheme.surface),
    ) {
        options.forEachIndexed { index, option ->
            if (index > 0) {
                Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
            }
            val isSelected = selected == option.first
            Box(
                modifier = Modifier
                    .weight(1f)
                    .background(if (isSelected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                    .selectable(selected = isSelected, role = Role.RadioButton) { viewModel.selectDecision(option.first) }
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(horizontal = 8.dp, vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(option.second),
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

/** Digit-aligned figures for timestamps and counts — presentation only, never a new value. */
private val TabularFigures = TextStyle(fontFeatureSettings = "tnum")

/** One line in the screen's notice region: tone dot + the message exactly as the state holds it. */
@Composable
private fun NoticeLine(text: String, tone: ChipTone, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val dot = when (tone) {
        ChipTone.POSITIVE -> colors.primary
        ChipTone.WARNING -> colors.tertiary
        ChipTone.ERROR -> colors.error
        ChipTone.NEUTRAL -> colors.outline
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.padding(top = 4.dp).size(7.dp).background(dot, CircleShape))
        Text(text, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
    }
}

@Composable
private fun NoticeRow(text: String, tone: ChipTone, divider: Boolean) {
    NoticeLine(text, tone, Modifier.fillMaxWidth().sheetRow(divider))
}
