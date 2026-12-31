package ke.co.baharilink.baharimrv.ui.verification

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.BuildConfig
import ke.co.baharilink.baharimrv.data.remote.ChainBlockDto
import ke.co.baharilink.baharimrv.data.remote.ProofDto
import ke.co.baharilink.baharimrv.domain.proofQrContent
import ke.co.baharilink.baharimrv.domain.openSharedFile
import ke.co.baharilink.baharimrv.domain.shareSharedFile
import ke.co.baharilink.baharimrv.ui.components.Disclosure
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.MicroLabel
import ke.co.baharilink.baharimrv.ui.components.NavyLedgerCard
import ke.co.baharilink.baharimrv.ui.components.SheetDefRow
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.chainNetworkLabel
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.groupThousands
import ke.co.baharilink.baharimrv.ui.components.hairlineTop
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.stateTone
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.resolve

@Composable
fun VerifiableProofCard(
    proof: ProofDto,
    state: VerificationUiState,
    viewModel: VerificationViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    LaunchedEffect(proof.id) { viewModel.loadProofPublicUrl(proof.id) }

    val qrContent = remember(proof.id, state.proofPublicUrls[proof.id]) {
        proofQrContent(proof.id, state.proofPublicUrls[proof.id], BuildConfig.API_BASE_URL)
    }
    val qrBitmap by rememberQrImageBitmap(qrContent, sizePx = 384)
    val shareChooserTitle = stringResource(R.string.proof_share_chooser)
    val shareSubject = stringResource(R.string.share_subject_proof_versioned, proof.version)

    LaunchedEffect(proof.id, state.pendingProofOpenKeys) {
        val pending = state.pendingProofOpenKeys.filter { it.startsWith("${proof.id}:") }
        for (key in pending) {
            val item = state.downloadedProofs[key]
            if (item != null) {
                val opened = runCatching { context.openSharedFile(item) }.getOrDefault(false)
                viewModel.onProofOpenHandled(key, opened, item.savedToDownloads)
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // ── the artefact itself: navy panel, claim as the headline, version as the kicker ──
        NavyLedgerCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.proof_version_kicker, proof.version),
                    style = MaterialTheme.typography.labelMedium,
                    color = NavyMuted,
                    modifier = Modifier.weight(1f),
                )
                StatusChip(proof.status, tone = stateTone(proof.status))
            }
            Text(proof.claimSummary, style = MaterialTheme.typography.titleMedium)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                NavyKeyValue(stringResource(R.string.market_label_project), proof.projectName)
                NavyKeyValue(stringResource(R.string.proof_kv_generated), formatInstant(proof.generatedAt))
                NavyKeyValue(stringResource(R.string.proof_kv_type), proof.proofType)
                proof.issuerDid?.let { NavyKeyValue(stringResource(R.string.proof_kv_issuer), it) }
                NavyKeyValue(stringResource(R.string.proof_kv_id), proof.id)
            }
            proof.supersededBy?.let {
                Text(stringResource(R.string.proof_superseded, it), style = MaterialTheme.typography.bodySmall, color = NavyMuted)
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Surface(
                    color = Color.White,
                    border = BorderStroke(1.dp, NavyLine),
                    shape = MaterialTheme.shapes.small,
                ) {
                    Box(modifier = Modifier.size(188.dp), contentAlignment = Alignment.Center) {
                        val image = qrBitmap
                        if (image != null) {
                            Image(
                                bitmap = image,
                                contentDescription = stringResource(R.string.proof_qr_desc, proof.id),
                                modifier = Modifier.size(180.dp),
                            )
                        } else {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        }
                    }
                }
                Text(
                    stringResource(R.string.proof_scan_hint),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 8.dp),
                )
                TextButton(
                    onClick = {
                        runCatching {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, shareSubject)
                                putExtra(Intent.EXTRA_TEXT, qrContent)
                            }
                            context.startActivity(Intent.createChooser(send, shareChooserTitle))
                        }
                    },
                    modifier = Modifier.height(48.dp),
                ) { Text(stringResource(R.string.proof_action_share_link)) }
            }

            // The attestation is a footer: it says who decided, what they decided and when.
            proof.verifierAttestation?.let {
                Text(
                    stringResource(R.string.proof_verifier_line, it.organization, it.decision, formatInstant(it.timestamp)),
                    style = MaterialTheme.typography.bodySmall,
                    color = NavyMuted,
                    modifier = Modifier.fillMaxWidth().hairlineTop(NavyLine).padding(top = 11.dp),
                )
            }
        }

        // ── integration modes: words per row, with the chain reference under the mode it belongs to ──
        proof.modes?.let { modes ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MicroLabel(stringResource(R.string.proof_micro_modes))
                GroupSheet {
                    Column(Modifier.fillMaxWidth().sheetRow(divider = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        ModeRow(stringResource(R.string.proof_mode_chain), modes.chain)
                        proof.chain?.let { ChainReference(it) }
                    }
                    Column(Modifier.fillMaxWidth().sheetRow()) { ModeRow(stringResource(R.string.proof_mode_satellite), modes.satellite) }
                    Column(Modifier.fillMaxWidth().sheetRow(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        ModeRow(stringResource(R.string.proof_mode_registry), modes.registry)
                        if (proof.registryReferences.isNotEmpty()) {
                            Text(
                                stringResource(R.string.proof_registry_line, proof.registryReferences.joinToString()),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        if (proof.modes == null && (proof.chain != null || proof.registryReferences.isNotEmpty())) {
            // No modes reported: the chain and registry claims still get their own row, unlabelled.
            GroupSheet {
                Column(Modifier.fillMaxWidth().sheetRow(divider = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    proof.chain?.let { ChainReference(it) }
                    if (proof.registryReferences.isNotEmpty()) {
                        Text(
                            stringResource(R.string.proof_registry_line, proof.registryReferences.joinToString()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // ── manifest and the server's own sandbox caveat ──
        val manifestRows = buildList {
            if (proof.manifestHash?.isNotBlank() == true) add("hash")
            if (proof.evidenceManifest.isNotEmpty()) add("entries")
            if (proof.sandboxNotice?.isNotBlank() == true) add("sandbox")
        }
        if (manifestRows.isNotEmpty()) {
            GroupSheet {
                manifestRows.forEachIndexed { index, row ->
                    when (row) {
                        "hash" -> SheetDefRow(
                            stringResource(R.string.proof_kv_manifest_hash),
                            proof.manifestHash.orEmpty(),
                            divider = index > 0,
                            monospace = true,
                        )
                        "entries" -> SheetDefRow(
                            stringResource(R.string.proof_kv_evidence_entries),
                            groupThousands(proof.evidenceManifest.size.toString()),
                            divider = index > 0,
                            monospace = true,
                        )
                        else -> Column(
                            modifier = Modifier.fillMaxWidth().sheetRow(index > 0),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(stringResource(R.string.proof_sandbox_notice), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                proof.sandboxNotice.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }

        if (proof.evidenceManifest.isNotEmpty()) {
            Disclosure(
                title = stringResource(R.string.proof_manifest_title),
                subtitle = stringResource(R.string.proof_manifest_entries, proof.evidenceManifest.size),
                trailingValue = groupThousands(proof.evidenceManifest.size.toString()),
            ) {
                GroupSheet {
                    proof.evidenceManifest.forEachIndexed { index, entry ->
                        Column(
                            modifier = Modifier.fillMaxWidth().sheetRow(index > 0),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                entry.name,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                stringResource(
                                    R.string.proof_manifest_entry,
                                    entry.kind ?: stringResource(R.string.proof_manifest_kind_file),
                                    entry.access,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(entry.sha256, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }

        // ── downloads: one hairline row per offered format ──
        MicroLabel(stringResource(R.string.proof_micro_downloads))
        val formats = remember(proof.availableFormats) {
            (proof.availableFormats.map { it.trim().lowercase() }.filter { it in setOf("pdf", "json", "zip") } + listOf("pdf")).distinct()
        }
        GroupSheet {
            formats.forEachIndexed { index, format ->
                ProofDownloadRow(
                    format = format,
                    proof = proof,
                    state = state,
                    viewModel = viewModel,
                    divider = index > 0,
                )
            }
        }
    }
}

@Composable
private fun ProofDownloadRow(
    format: String,
    proof: ProofDto,
    state: VerificationUiState,
    viewModel: VerificationViewModel,
    divider: Boolean,
) {
    val context = LocalContext.current
    val key = proofDownloadKey(proof.id, format)
    val downloaded = state.downloadedProofs[key]
    val busy = key in state.downloadsInProgress
    val shareFailedMessage = UiText(R.string.ver_feedback_no_share_app)
    val savedToDownloadsMessage = UiText(R.string.ver_feedback_saved_downloads)
    val savedToAppStorageMessage = UiText(R.string.ver_feedback_saved_app_storage)
    Column(
        modifier = Modifier.fillMaxWidth().sheetRow(divider),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                format.uppercase(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            if (downloaded == null) {
                OutlinedButton(
                    onClick = { viewModel.downloadProof(proof, format) },
                    enabled = !busy,
                    modifier = Modifier.height(48.dp),
                ) { Text(if (busy) stringResource(R.string.ver_action_downloading) else stringResource(R.string.ver_action_download)) }
            } else {
                Button(
                    onClick = {
                        val opened = runCatching { context.openSharedFile(downloaded) }.getOrDefault(false)
                        if (!opened) {
                            val msg = if (downloaded.savedToDownloads) {
                                savedToDownloadsMessage
                            } else {
                                savedToAppStorageMessage
                            }
                            viewModel.setProofFeedback(key, msg)
                        }
                    },
                    modifier = Modifier.height(48.dp),
                ) { Text(stringResource(R.string.market_action_open)) }
                OutlinedButton(
                    onClick = {
                        val ok = runCatching { context.shareSharedFile(downloaded) }.getOrDefault(false)
                        if (!ok) viewModel.setProofFeedback(key, shareFailedMessage)
                    },
                    modifier = Modifier.height(48.dp),
                ) { Text(stringResource(R.string.market_action_share)) }
            }
        }
        if (downloaded != null && !busy) {
            TextButton(onClick = { viewModel.downloadProof(proof, format) }, modifier = Modifier.height(48.dp)) {
                Text(stringResource(R.string.proof_download_again, format.uppercase()))
            }
        }
        state.proofFeedback[key]?.let {
            Text(it.resolve(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The chain claim and its transaction read together, under the mode that produced them. */
@Composable
private fun ChainReference(chain: ChainBlockDto) {
    Text(
        stringResource(
            R.string.proof_ledger_line,
            chainNetworkLabel(chain.network),
            chain.transactionReference ?: stringResource(R.string.proof_no_reference),
        ),
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
    )
    chain.explorerUrl?.let {
        Text(stringResource(R.string.ver_event_explorer, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val NavyMuted = Color(0xFFB4C9DA)
private val NavyLine = Color(0xFF2A4356)

@Composable
private fun NavyKeyValue(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = NavyMuted, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
    }
}
