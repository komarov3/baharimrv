package ke.co.baharilink.baharimrv.ui.verification

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.data.remote.DocumentDto
import ke.co.baharilink.baharimrv.data.remote.ProvenanceDto
import ke.co.baharilink.baharimrv.data.remote.ProvenanceEventDto
import ke.co.baharilink.baharimrv.data.remote.QueueItemDto
import ke.co.baharilink.baharimrv.data.remote.VerificationStageDto
import ke.co.baharilink.baharimrv.domain.EvidenceReferenceTarget
import ke.co.baharilink.baharimrv.domain.isReportDocumentKind
import ke.co.baharilink.baharimrv.domain.mergeDocuments
import ke.co.baharilink.baharimrv.domain.resolveStageEvidenceReference
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.ContextHeader
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.ExpandableSection
import ke.co.baharilink.baharimrv.ui.components.LedgerCard
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.MicroLabel
import ke.co.baharilink.baharimrv.ui.components.SkeletonCard
import ke.co.baharilink.baharimrv.ui.components.StageNumberCircle
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.chainNetworkLabel
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.stateTone

@Composable
fun VerificationScreen(
    onBack: () -> Unit,
    viewModel: VerificationViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            ContextHeader(
                title = "Verification pipeline",
                subtitle = if (state.activityId.isBlank()) {
                    "Queue · activities awaiting an independent decision"
                } else {
                    "Activity ${state.activityId}"
                },
                leading = {
                    IconButton(onClick = if (state.activityId.isBlank()) onBack else viewModel::showQueue) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                trailing = {
                    if (state.activityId.isNotBlank()) {
                        TextButton(onClick = viewModel::showQueue, modifier = Modifier.height(48.dp)) { Text("All requests") }
                    }
                },
            )
        }

        if (state.activityId.isBlank()) {
            state.error?.let { error -> item { Notice(error, isError = true) } }
            item { ActivityLookup(state, viewModel) }
            item { PublicProofLookupCard() }
            when (val queue = state.queue) {
                LoadState.Loading -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        repeat(2) { SkeletonCard(lines = 2) }
                    }
                }
                is LoadState.Error -> item { ErrorState(queue.message, viewModel::loadQueue) }
                is LoadState.Success -> {
                    if (queue.data.isEmpty()) {
                        item { EmptyState("Nothing waiting", "The server returned no open verification requests.") }
                    } else {
                        item { MicroLabel("Open requests · ${queue.data.size}") }
                        items(queue.data, key = { it.id }) { item ->
                            QueueRow(item) { viewModel.openActivity(item.activityId) }
                        }
                    }
                }
                null -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        repeat(2) { SkeletonCard(lines = 2) }
                    }
                }
            }
        } else {
            state.message?.let { item { Notice(it) } }
            state.error?.let { item { Notice(it, isError = true) } }
            when (val provenance = state.provenance) {
                LoadState.Loading -> {
                    item { SkeletonCard(lines = 4) }
                    if (state.detail != null || state.detailLoading || state.detailError != null) {
                        item { VerificationEvidenceSection(state, viewModel) }
                    }
                }
                is LoadState.Error -> {
                    item { ErrorState(provenance.message, viewModel::load) }
                    item { VerificationEvidenceSection(state, viewModel) }
                }
                is LoadState.Success -> item { ProvenanceContent(provenance.data, state, viewModel) }
                null -> item { EmptyState("No activity loaded", "Field, audit, and provenance events will appear here.") }
            }
        }
    }
}

@Composable
private fun ActivityLookup(state: VerificationUiState, viewModel: VerificationViewModel) {
    LedgerCard(contentPadding = 12.dp) {
        Text("Load an activity", style = MaterialTheme.typography.titleSmall)
        Text(
            "Opens the provenance and field evidence the server publishes for one activity.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = state.lookupInput,
            onValueChange = viewModel::updateLookupInput,
            label = { Text("Activity ID") },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = viewModel::submitLookup, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Load timeline") }
    }
}

@Composable
private fun QueueRow(item: QueueItemDto, onOpen: () -> Unit) {
    LedgerCard(modifier = Modifier.clickable(onClick = onOpen), contentPadding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.projectName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusChip(item.status, tone = stateTone(item.status))
        }
        Text(
            "${item.plotCode ?: "No plot code"} • ${item.recordsCount} records • ${item.evidenceCount} evidence",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Requested ${formatInstant(item.requestedAt)} • methodology ${item.methodologyVersion ?: "unspecified"}",
            style = MaterialTheme.typography.bodySmall,
        )
        if (item.unsignedRecords > 0) {
            Text(
                "${item.unsignedRecords} record(s) carry an unsigned identity attestation.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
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
        Text(
            "Completion claims and independent verification stay separate events. Nothing here is inferred from missing data.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        VerificationEvidenceSection(state, viewModel)

        MicroLabel("Pipeline")
        if (provenance.stages.isEmpty()) {
            EmptyState("No stages returned", "The server published no pipeline for this activity.")
        } else {
            provenance.stages.forEachIndexed { index, stage ->
                StageStep(
                    stage = stage,
                    number = (index + 1).toString(),
                    isLast = index == provenance.stages.lastIndex,
                    state = state,
                    viewModel = viewModel,
                    provenanceDocuments = provenance.documents,
                )
            }
        }

        val allDocuments = mergeDocuments(state.documents, provenance.documents)
        var showAllDocuments by remember(state.activityId) { mutableStateOf(false) }
        val reportDocuments = allDocuments.filter { isReportDocumentKind(it.kind) }
        val documentsToShow = when {
            showAllDocuments || reportDocuments.isEmpty() -> allDocuments
            else -> reportDocuments
        }

        MicroLabel(if (documentsToShow.size != allDocuments.size) "Documents · PDD and monitoring reports (${documentsToShow.size} of ${allDocuments.size})" else "Documents (${allDocuments.size})")
        if (allDocuments.isEmpty()) {
            Text(
                "No project documents returned by the server.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            documentsToShow.forEach { document -> DocumentRow(document, state, viewModel) }
            if (reportDocuments.isNotEmpty() && reportDocuments.size < allDocuments.size) {
                TextButton(
                    onClick = { showAllDocuments = !showAllDocuments },
                    modifier = Modifier.height(48.dp),
                ) { Text(if (showAllDocuments) "Show PDD / monitoring reports only" else "Show all project documents (${allDocuments.size})") }
            }
        }

        ExpandableSection("Activity actions") { ActivityActions(state, viewModel) }
        ExpandableSection("Provenance timeline (${provenance.events.size})") {
            if (provenance.events.isEmpty()) {
                Text(
                    "No provenance events. No ledger confirmation is assumed until the server publishes one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                provenance.events.forEach { event -> EventRow(event) }
            }
        }
        ExpandableSection("Chain-of-custody proof") { ProofPanel(state, viewModel) }
        if (state.requestId != null) {
            ExpandableSection("Verifier decision", initiallyExpanded = true) { DecisionPanel(state, viewModel) }
        }
        ExpandableSection("Verify another proof by ID or QR image") {
            PublicProofLookupCard()
        }
    }
}

/** Wireframe C3: numbered circles joined by a rail, stage detail beside each one. */
@Composable
private fun StageStep(
    stage: VerificationStageDto,
    number: String,
    isLast: Boolean,
    state: VerificationUiState,
    viewModel: VerificationViewModel,
    provenanceDocuments: List<DocumentDto>,
) {
    val tone = stateTone(stage.status)
    val allDocuments = remember(state.documents, provenanceDocuments) { mergeDocuments(state.documents, provenanceDocuments) }
    val activityEvidence = state.detail?.activityEvidence.orEmpty()
    Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Column(
            modifier = Modifier.width(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            StageNumberCircle(number = number, isCompleted = tone == ChipTone.POSITIVE)
            if (!isLast) {
                Column(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.outlineVariant),
                ) {}
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp, bottom = if (isLast) 0.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stage.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                StatusChip(stage.status, tone = tone)
            }
            Text(
                listOfNotNull(stage.owner?.let { "Owner: $it" } ?: "Owner: unassigned", formatInstant(stage.timestamp))
                    .joinToString(" • "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            stage.exception?.let {
                Text("Exception: $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            stage.nextAction?.let {
                Text("Next action: $it", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            }
            if (stage.evidenceReferences.isNotEmpty()) {
                ExpandableSection("Evidence (${stage.evidenceReferences.size})") {
                    stage.evidenceReferences.forEach { reference ->
                        val target = resolveStageEvidenceReference(reference, allDocuments, state.monitoringRecords, activityEvidence)
                        StageEvidenceReferenceRow(target, state, viewModel)
                    }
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
                Text("Matched project document", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                DocumentRow(target.document, state, viewModel)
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
                    Text(target.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                    Text(
                        if (selected) "Selected — highlighted in Evidence and monitoring records above" else "Tap to highlight in Evidence and monitoring records above",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("Ref ${target.recordId.take(16)}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    Text(target.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text(if (isLoading) "Loading…" else if (bytes != null) "Reload" else "Load", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                if (isLoading) Text("Downloading media…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                state.mediaErrors[target.evidenceId]?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { viewModel.loadEvidenceMedia(target.evidenceId, target.sha256, scopeActivityId) }, enabled = !isLoading) {
                        Text("Retry download")
                    }
                }
                if (bytes != null) {
                    when (state.evidenceHashStatus[target.evidenceId]) {
                        ke.co.baharilink.baharimrv.domain.HashVerification.MISMATCH -> Text(
                            "Hash mismatch: downloaded bytes do not match the recorded SHA-256. Treat this media as unverified.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold,
                        )
                        ke.co.baharilink.baharimrv.domain.HashVerification.MATCHED -> Text(
                            "SHA-256 verified against recorded hash.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        else -> Unit
                    }
                    val isImage = target.mediaType?.startsWith("image/") == true || target.mediaType == null
                    if (isImage) {
                        var fullScreen by remember(target.evidenceId) { mutableStateOf(false) }
                        EvidencePhoto(bytes = bytes, description = target.label, onPreview = { fullScreen = true })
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
                                                contentDescription = target.label,
                                                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                        TextButton(onClick = { fullScreen = false }, modifier = Modifier.align(Alignment.TopEnd).padding(16.dp)) {
                                            Text("Close", color = androidx.compose.ui.graphics.Color.White)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Text("Media downloaded (${bytes.size} bytes). Use Evidence and monitoring above to play it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        is EvidenceReferenceTarget.UnlinkedTarget -> {
            Column(modifier = Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(target.label, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("No direct download link for this reference", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DocumentRow(
    document: DocumentDto,
    state: VerificationUiState,
    viewModel: VerificationViewModel,
) {
    val tone = stateTone(document.status)
    LedgerCard(contentPadding = 12.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Default.Description,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = when (tone) {
                    ChipTone.POSITIVE -> MaterialTheme.colorScheme.primary
                    ChipTone.WARNING -> MaterialTheme.colorScheme.tertiary
                    ChipTone.ERROR -> MaterialTheme.colorScheme.error
                    ChipTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Column(Modifier.weight(1f)) {
                Text(document.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val kind = document.kind?.takeIf { it.isNotBlank() }?.let { "$it • " }.orEmpty()
                Text(
                    "${kind}version ${document.version ?: "unspecified"} • updated ${formatInstant(document.updatedAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            StatusChip(document.status, tone = tone)
        }
        SharedDownloadActionButtons(
            downloadKey = document.id,
            download = state.downloadedDocuments[document.id],
            busy = document.id in state.downloadsInProgress,
            feedback = state.documentFeedback[document.id],
            pendingOpenIds = state.pendingDocumentOpenIds,
            onDownload = { openAfter -> viewModel.downloadDocument(document, openAfter) },
            onOpenHandled = viewModel::onDocumentOpenHandled,
            onFeedback = viewModel::setDocumentFeedback,
            openButtonLabel = "Open",
        )
    }
}

@Composable
private fun ActivityActions(state: VerificationUiState, viewModel: VerificationViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = state.disputeReason,
            onValueChange = { value -> viewModel.update { it.copy(disputeReason = value) } },
            label = { Text("What is contested?") },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = viewModel::dispute,
                enabled = !state.working && state.disputeReason.isNotBlank(),
                modifier = Modifier.weight(1f).height(48.dp),
            ) { Text("Dispute") }
            OutlinedButton(
                onClick = viewModel::retryAnchor,
                enabled = !state.working,
                modifier = Modifier.weight(1f).height(48.dp),
            ) { Text("Retry anchor") }
        }
        Button(onClick = viewModel::markAchieved, enabled = !state.working, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("Mark activity achieved")
        }
        Text(
            "Marking achieved records the manager's claim only; it is verified independently.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EventRow(event: ProvenanceEventDto) {
    LedgerCard(contentPadding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(event.type.replace('_', ' '), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusChip(event.status, tone = stateTone(event.status))
        }
        Text(
            "Actor: ${event.actor} • ${formatInstant(event.timestamp)} • v${event.version}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        event.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text(
            "Reference: ${event.chainReference ?: "not anchored"} on ${chainNetworkLabel(event.network)}",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
        event.commitment?.let {
            Text(
                "Commitment: $it",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
        event.explorerUrl?.let {
            Text("Explorer: $it", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ProofPanel(state: VerificationUiState, viewModel: VerificationViewModel) {
    when (val proofs = state.proofs) {
        LoadState.Loading -> SkeletonCard(lines = 2)
        is LoadState.Error -> ErrorState(proofs.message, viewModel::load)
        is LoadState.Success -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (proofs.data.isEmpty()) {
                EmptyState("No proof issued yet", "A proof is built from server state once an achievement exists.")
            }
            proofs.data.forEach { proof -> VerifiableProofCard(proof, state, viewModel) }
            Button(
                onClick = viewModel::generateProof,
                enabled = !state.working && state.achievementId != null,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text(if (state.working) "Working…" else "Generate proof from current state") }
        }
        null -> Text(
            "Load the activity to see the proofs the server holds.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DecisionPanel(state: VerificationUiState, viewModel: VerificationViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Needs your password. The server records the decision and anchors it as its own event.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DecisionChip("approve", "Approve", state.decision, viewModel)
            DecisionChip("request_corrections", "Corrections", state.decision, viewModel)
            DecisionChip("reject", "Reject", state.decision, viewModel)
        }
        OutlinedTextField(
            value = state.methodologyVersion,
            onValueChange = { value -> viewModel.update { it.copy(methodologyVersion = value) } },
            label = { Text("Methodology version applied") },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.notes,
            onValueChange = { value -> viewModel.update { it.copy(notes = value) } },
            label = { Text("Written rationale (required)") },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.password,
            onValueChange = { value -> viewModel.update { it.copy(password = value) } },
            label = { Text("Confirmation password") },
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
                    "Step-up password confirmation failed. If you sign in with SSO and have no local password, open Profile and set a local confirmation password, then return here and enter it. Also confirm your account is the assigned verifier.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }
        Button(
            onClick = viewModel::submitDecision,
            enabled = !state.working && state.decision.isNotBlank() && state.password.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) { Text(if (state.working) "Recording…" else "Record decision") }
    }
}

@Composable
private fun DecisionChip(value: String, label: String, selected: String, viewModel: VerificationViewModel) {
    FilterChip(
        selected = selected == value,
        onClick = { viewModel.selectDecision(value) },
        label = { Text(label) },
    )
}

@Composable
private fun Notice(text: String, isError: Boolean = false) {
    LedgerCard(contentPadding = 12.dp) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
    }
}
