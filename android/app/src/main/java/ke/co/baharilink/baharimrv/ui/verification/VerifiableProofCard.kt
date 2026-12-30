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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ke.co.baharilink.baharimrv.BuildConfig
import ke.co.baharilink.baharimrv.data.remote.ProofDto
import ke.co.baharilink.baharimrv.domain.proofQrContent
import ke.co.baharilink.baharimrv.domain.openSharedFile
import ke.co.baharilink.baharimrv.domain.shareSharedFile
import ke.co.baharilink.baharimrv.ui.components.ExpandableSection
import ke.co.baharilink.baharimrv.ui.components.LedgerCard
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.chainNetworkLabel
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.stateTone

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

    LedgerCard(modifier = modifier, contentPadding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Proof v${proof.version}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusChip(proof.status, tone = stateTone(proof.status))
        }
        Text(proof.claimSummary, style = MaterialTheme.typography.bodyMedium)
        Text(
            "${proof.projectName} • generated ${formatInstant(proof.generatedAt)} • type ${proof.proofType}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Surface(
                color = Color.White,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = MaterialTheme.shapes.small,
            ) {
                Box(modifier = Modifier.size(188.dp), contentAlignment = Alignment.Center) {
                    val image = qrBitmap
                    if (image != null) {
                        Image(
                            bitmap = image,
                            contentDescription = "QR code to verify proof ${proof.id}",
                            modifier = Modifier.size(180.dp),
                        )
                    } else {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }
                }
            }
            Text(
                "Scan or share to verify this proof",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                proof.id,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(
                onClick = {
                    runCatching {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "BahariMRV proof v${proof.version}")
                            putExtra(Intent.EXTRA_TEXT, qrContent)
                        }
                        context.startActivity(Intent.createChooser(send, "Share proof link"))
                    }
                },
                modifier = Modifier.height(48.dp),
            ) { Text("Share verification link") }
        }

        HorizontalDivider()

        proof.issuerDid?.let {
            Text("Issuer: $it", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        proof.verifierAttestation?.let {
            Text("Verifier: ${it.organization} • ${it.decision} • ${formatInstant(it.timestamp)}", style = MaterialTheme.typography.bodySmall)
        }
        proof.modes?.let { modes ->
            Text("Integration modes", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ModeRow("Chain", modes.chain)
            ModeRow("Satellite", modes.satellite)
            ModeRow("Registry", modes.registry)
        }
        proof.chain?.let { chain ->
            Text(
                "Ledger: ${chainNetworkLabel(chain.network)} • ${chain.transactionReference ?: "no reference"}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
            chain.explorerUrl?.let {
                Text("Explorer: $it", style = MaterialTheme.typography.bodySmall)
            }
        }
        proof.manifestHash?.takeIf { it.isNotBlank() }?.let {
            Text("Manifest SHA-256", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        if (proof.evidenceManifest.isNotEmpty()) {
            ExpandableSection("Evidence manifest (${proof.evidenceManifest.size})") {
                proof.evidenceManifest.forEach { entry ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                        Text(entry.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Text(
                            "${entry.kind ?: "file"} • access ${entry.access}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(entry.sha256, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
        if (proof.registryReferences.isNotEmpty()) {
            Text("Registry: ${proof.registryReferences.joinToString()}", style = MaterialTheme.typography.bodySmall)
        }
        proof.sandboxNotice?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        }
        proof.supersededBy?.let { Text("Superseded by proof $it", style = MaterialTheme.typography.bodySmall) }

        HorizontalDivider()
        Text("Download proof files", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val formats = remember(proof.availableFormats) {
            (proof.availableFormats.map { it.trim().lowercase() }.filter { it in setOf("pdf", "json", "zip") } + listOf("pdf")).distinct()
        }
        formats.forEach { format ->
            val key = proofDownloadKey(proof.id, format)
            val downloaded = state.downloadedProofs[key]
            val busy = key in state.downloadsInProgress
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(format.uppercase(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    if (downloaded == null) {
                        OutlinedButton(
                            onClick = { viewModel.downloadProof(proof, format) },
                            enabled = !busy,
                            modifier = Modifier.height(48.dp),
                        ) { Text(if (busy) "Downloading…" else "Download") }
                    } else {
                        Button(
                            onClick = {
                                val opened = runCatching { context.openSharedFile(downloaded) }.getOrDefault(false)
                                if (!opened) {
                                    val msg = if (downloaded.savedToDownloads) {
                                        "Saved to Downloads — no installed viewer opened it"
                                    } else {
                                        "Saved to app storage — no installed viewer opened it"
                                    }
                                    viewModel.setProofFeedback(key, msg)
                                }
                            },
                            modifier = Modifier.height(48.dp),
                        ) { Text("Open") }
                        OutlinedButton(
                            onClick = {
                                val ok = runCatching { context.shareSharedFile(downloaded) }.getOrDefault(false)
                                if (!ok) viewModel.setProofFeedback(key, "No installed app could open the share sheet.")
                            },
                            modifier = Modifier.height(48.dp),
                        ) { Text("Share") }
                    }
                }
                if (downloaded != null && !busy) {
                    TextButton(onClick = { viewModel.downloadProof(proof, format) }, modifier = Modifier.height(48.dp)) {
                        Text("Download ${format.uppercase()} again")
                    }
                }
                state.proofFeedback[key]?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
