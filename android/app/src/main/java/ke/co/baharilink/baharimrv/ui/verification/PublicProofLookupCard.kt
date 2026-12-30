package ke.co.baharilink.baharimrv.ui.verification

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonElement
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.data.remote.ProofDto
import ke.co.baharilink.baharimrv.domain.HonestTone
import ke.co.baharilink.baharimrv.domain.integrationModeLabel
import ke.co.baharilink.baharimrv.domain.integrationModeTone
import ke.co.baharilink.baharimrv.domain.parseProofReference
import ke.co.baharilink.baharimrv.domain.parseVerificationChecks
import ke.co.baharilink.baharimrv.domain.verificationErrorMessage
import ke.co.baharilink.baharimrv.domain.verificationScalarRows
import ke.co.baharilink.baharimrv.domain.verificationStatusTone
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.KeyValue
import ke.co.baharilink.baharimrv.ui.components.LedgerCard
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.stateTone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PublicProofLookupUiState(
    val input: String = "",
    val resolvedId: String? = null,
    val proof: ProofDto? = null,
    val publicUrl: String? = null,
    val verification: JsonElement? = null,
    val loading: Boolean = false,
    val scanning: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
)

@HiltViewModel
class PublicProofLookupViewModel @Inject constructor(
    private val api: BahariMrvApi,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(PublicProofLookupUiState())
    val state = _state.asStateFlow()

    fun updateInput(value: String) = _state.update { it.copy(input = value) }

    fun verifyInput() {
        val id = parseProofReference(_state.value.input)
        if (id == null) {
            _state.update { it.copy(error = "Enter a valid proof ID or public proof link.", notice = null) }
            return
        }
        loadProofById(id)
    }

    fun onQrImageSelected(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            _state.update { it.copy(scanning = true, error = null, notice = null) }
            val decoded = try {
                decodeQrFromImageUri(appContext, uri)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (decoded == null) {
                _state.update { it.copy(scanning = false, error = "No readable QR code found in that image") }
                return@launch
            }
            val proofId = parseProofReference(decoded)
            if (proofId == null) {
                _state.update {
                    it.copy(
                        scanning = false,
                        error = "The QR code in that image does not contain a valid proof reference.",
                    )
                }
                return@launch
            }
            _state.update { it.copy(scanning = false, input = proofId) }
            loadProofById(proofId)
        }
    }

    fun loadProofById(proofId: String) {
        viewModelScope.launch {
            _state.update {
                it.copy(loading = true, error = null, notice = null, resolvedId = proofId, input = it.input.ifBlank { proofId })
            }
            try {
                val response = api.publicProof(proofId)
                val freshVerification = try {
                    api.verifyPublicProof(proofId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                val combined = freshVerification ?: response.verification
                _state.update {
                    it.copy(
                        loading = false,
                        resolvedId = proofId,
                        proof = response.proof,
                        publicUrl = response.url,
                        verification = combined,
                        error = if (response.proof == null) "The server returned no proof for that ID." else null,
                        notice = if (freshVerification != null) {
                            "Verification checks re-run against the server's current state."
                        } else {
                            null
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(loading = false) }
                throw cancelled
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        proof = null,
                        verification = null,
                        publicUrl = null,
                        error = error.verificationErrorMessage(),
                        notice = null,
                    )
                }
            }
        }
    }

    fun refreshVerification() {
        val id = _state.value.resolvedId ?: parseProofReference(_state.value.input)
        if (id.isNullOrBlank()) {
            _state.update { it.copy(error = "Enter a proof ID or link before running verification.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, notice = null) }
            try {
                val result = api.verifyPublicProof(id)
                _state.update {
                    it.copy(loading = false, verification = result, notice = "Verification checks re-run against the server's current state.")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(loading = false, error = error.verificationErrorMessage()) }
            }
        }
    }
}

@Composable
fun PublicProofLookupCard(
    modifier: Modifier = Modifier,
    viewModel: PublicProofLookupViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val qrPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        viewModel.onQrImageSelected(uri)
    }

    LedgerCard(modifier = modifier) {
        Text("Public proof lookup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "Verify a BahariMRV proof by ID, public link, or a screenshot of its QR code.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = state.input,
            onValueChange = viewModel::updateInput,
            label = { Text("Proof ID or public proof link") },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = viewModel::verifyInput,
                enabled = !state.loading && !state.scanning,
                modifier = Modifier.weight(1f).height(48.dp),
            ) { Text(if (state.loading) "Verifying…" else "Verify proof") }
            OutlinedButton(
                onClick = { qrPicker.launch("image/*") },
                enabled = !state.loading && !state.scanning,
                modifier = Modifier.weight(1f).height(48.dp),
            ) { Text(if (state.scanning) "Reading QR…" else "Scan QR from image") }
        }
        if (state.scanning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

        state.error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        state.notice?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        val proof = state.proof
        if (proof != null || state.verification != null || state.publicUrl != null) {
            HorizontalDivider()
            if (proof != null) {
                PublicProofDetails(proof)
            }
            state.publicUrl?.let { url ->
                Text("Public link", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(url, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { sharePublicLink(context, url) }, modifier = Modifier.height(48.dp)) {
                        Text("Share public link")
                    }
                    TextButton(
                        onClick = viewModel::refreshVerification,
                        enabled = !state.loading,
                        modifier = Modifier.height(48.dp),
                    ) { Text("Re-run checks") }
                }
            } ?: run {
                TextButton(
                    onClick = viewModel::refreshVerification,
                    enabled = !state.loading,
                    modifier = Modifier.height(48.dp),
                ) { Text("Re-run verification checks") }
            }
            PublicVerificationSummary(state.verification)
        }
    }
}

@Composable
private fun PublicProofDetails(proof: ProofDto) {
    Text(proof.projectName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Proof v${proof.version} · ${proof.proofType}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        StatusChip(proof.status, tone = stateTone(proof.status))
    }
    Text(proof.claimSummary, style = MaterialTheme.typography.bodyMedium)
    KeyValue("Generated", formatInstant(proof.generatedAt))
    KeyValue("Proof ID", proof.id, monospace = true)

    proof.modes?.let { modes ->
        Text("Integration modes", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ModeRow("Chain", modes.chain)
        ModeRow("Satellite", modes.satellite)
        ModeRow("Registry", modes.registry)
    }
    proof.sandboxNotice?.takeIf { it.isNotBlank() }?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.Medium)
    }
    proof.manifestHash?.takeIf { it.isNotBlank() }?.let {
        Text("Manifest SHA-256", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}

@Composable
internal fun ModeRow(label: String, mode: String?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        StatusChip(integrationModeLabel(mode), tone = integrationModeTone(mode).toChipTone())
    }
}

@Composable
private fun PublicVerificationSummary(verification: JsonElement?) {
    Text("Verification checks", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    val scalarRows = verificationScalarRows(verification)
    if (scalarRows.isEmpty() && verification == null) {
        Text(
            "No verification summary returned by the server.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    scalarRows.forEach { row ->
        KeyValue(row.label, row.value, valueColor = honestToneColor(row.tone))
    }
    val checks = parseVerificationChecks(verification)
    checks.forEach { check ->
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(check.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                StatusChip(check.status, tone = verificationStatusTone(check.status).toChipTone())
            }
            check.detail?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

internal fun HonestTone.toChipTone(): ChipTone = when (this) {
    HonestTone.POSITIVE -> ChipTone.POSITIVE
    HonestTone.WARNING -> ChipTone.WARNING
    HonestTone.ERROR -> ChipTone.ERROR
    HonestTone.NEUTRAL -> ChipTone.NEUTRAL
}

@Composable
internal fun honestToneColor(tone: HonestTone): Color = when (tone) {
    HonestTone.POSITIVE -> MaterialTheme.colorScheme.primary
    HonestTone.WARNING -> MaterialTheme.colorScheme.tertiary
    HonestTone.ERROR -> MaterialTheme.colorScheme.error
    HonestTone.NEUTRAL -> Color.Unspecified
}

private fun sharePublicLink(context: Context, url: String) {
    runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "BahariMRV public proof")
            putExtra(Intent.EXTRA_TEXT, url)
        }
        context.startActivity(Intent.createChooser(send, "Share public proof link"))
    }
}
