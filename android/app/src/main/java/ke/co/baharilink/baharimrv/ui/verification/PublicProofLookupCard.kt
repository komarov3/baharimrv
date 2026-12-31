package ke.co.baharilink.baharimrv.ui.verification

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.data.remote.ProofDto
import ke.co.baharilink.baharimrv.domain.HonestTone
import ke.co.baharilink.baharimrv.domain.integrationModeText
import ke.co.baharilink.baharimrv.domain.integrationModeTone
import ke.co.baharilink.baharimrv.domain.parseProofReference
import ke.co.baharilink.baharimrv.domain.parseVerificationChecks
import ke.co.baharilink.baharimrv.domain.verificationErrorMessageText
import ke.co.baharilink.baharimrv.domain.verificationScalarRows
import ke.co.baharilink.baharimrv.domain.verificationStatusTone
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.MicroLabel
import ke.co.baharilink.baharimrv.ui.components.SheetDefRow
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.stateTone
import ke.co.baharilink.baharimrv.ui.resolve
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
    val error: UiText? = null,
    val notice: UiText? = null,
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
            _state.update { it.copy(error = UiText(R.string.proof_err_input_invalid), notice = null) }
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
                _state.update { it.copy(scanning = false, error = UiText(R.string.proof_err_qr_not_readable)) }
                return@launch
            }
            val proofId = parseProofReference(decoded)
            if (proofId == null) {
                _state.update {
                    it.copy(
                        scanning = false,
                        error = UiText(R.string.proof_err_qr_no_reference),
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
                        error = if (response.proof == null) UiText(R.string.proof_err_no_proof) else null,
                        notice = if (freshVerification != null) UiText(R.string.proof_notice_checks_rerun) else null,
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
                        error = error.verificationErrorMessageText(),
                        notice = null,
                    )
                }
            }
        }
    }

    fun refreshVerification() {
        val id = _state.value.resolvedId ?: parseProofReference(_state.value.input)
        if (id.isNullOrBlank()) {
            _state.update { it.copy(error = UiText(R.string.proof_err_id_required)) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, notice = null) }
            try {
                val result = api.verifyPublicProof(id)
                _state.update {
                    it.copy(loading = false, verification = result, notice = UiText(R.string.proof_notice_checks_rerun))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(loading = false, error = error.verificationErrorMessageText()) }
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
    val shareChooserTitle = stringResource(R.string.proof_share_public_chooser)
    val shareSubject = stringResource(R.string.share_subject_public_proof)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MicroLabel(stringResource(R.string.proof_micro_lookup))
        Text(
            stringResource(R.string.proof_lookup_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = state.input,
            onValueChange = viewModel::updateInput,
            label = { Text(stringResource(R.string.proof_field_id_or_link)) },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = viewModel::verifyInput,
                enabled = !state.loading && !state.scanning,
                modifier = Modifier.weight(1f).height(48.dp),
            ) { Text(if (state.loading) stringResource(R.string.proof_action_verifying) else stringResource(R.string.proof_action_verify)) }
            OutlinedButton(
                onClick = { qrPicker.launch("image/*") },
                enabled = !state.loading && !state.scanning,
                modifier = Modifier.weight(1f).height(48.dp),
            ) { Text(if (state.scanning) stringResource(R.string.proof_action_reading_qr) else stringResource(R.string.proof_action_scan_qr)) }
        }
        if (state.scanning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

        // One notice region: tone carries recoverability, the words come from string resources.
        val lookupNotices = buildList<Pair<UiText, ChipTone>> {
            state.error?.let { add(it to ChipTone.ERROR) }
            state.notice?.let { add(it to ChipTone.NEUTRAL) }
        }
        if (lookupNotices.isNotEmpty()) {
            GroupSheet {
                lookupNotices.forEachIndexed { index, notice ->
                    LookupNoticeRow(notice.first.resolve(), notice.second, divider = index > 0)
                }
            }
        }

        val proof = state.proof
        if (proof != null || state.verification != null || state.publicUrl != null) {
            if (proof != null) {
                PublicProofDetails(proof)
            }
            state.publicUrl?.let { url ->
                GroupSheet {
                    Column(Modifier.fillMaxWidth().sheetRow(divider = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.proof_public_link), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(url, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().sheetRow(),
                    ) {
                        TextButton(
                            onClick = {
                                sharePublicLink(context, url, shareChooserTitle, shareSubject)
                            },
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text(stringResource(R.string.proof_action_share_public_link))
                        }
                        TextButton(
                            onClick = viewModel::refreshVerification,
                            enabled = !state.loading,
                            modifier = Modifier.height(48.dp),
                        ) { Text(stringResource(R.string.proof_action_rerun)) }
                    }
                }
            } ?: run {
                TextButton(
                    onClick = viewModel::refreshVerification,
                    enabled = !state.loading,
                    modifier = Modifier.height(48.dp),
                ) { Text(stringResource(R.string.proof_action_rerun_checks)) }
            }
            PublicVerificationSummary(state.verification)
        }
    }
}

@Composable
private fun PublicProofDetails(proof: ProofDto) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(proof.projectName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.proof_summary_line, proof.version, proof.proofType), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            StatusChip(proof.status, tone = stateTone(proof.status))
        }
        Text(proof.claimSummary, style = MaterialTheme.typography.bodyMedium)
    }
    val detailRows = buildList {
        add("generated")
        add("id")
        if (proof.modes != null) add("modes")
        if (proof.sandboxNotice?.isNotBlank() == true) add("sandbox")
        if (proof.manifestHash?.isNotBlank() == true) add("hash")
    }
    GroupSheet {
        detailRows.forEachIndexed { index, row ->
            when (row) {
                "generated" -> SheetDefRow(stringResource(R.string.proof_kv_generated), formatInstant(proof.generatedAt), divider = index > 0)
                "id" -> SheetDefRow(stringResource(R.string.proof_kv_id), proof.id, divider = index > 0, monospace = true)
                "sandbox" -> Column(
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
                "hash" -> Column(
                    modifier = Modifier.fillMaxWidth().sheetRow(index > 0),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(stringResource(R.string.proof_kv_manifest_hash), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(proof.manifestHash.orEmpty(), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
                else -> proof.modes?.let { modes ->
                    Column(modifier = Modifier.fillMaxWidth().sheetRow(index > 0), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.proof_micro_modes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ModeRow(stringResource(R.string.proof_mode_chain), modes.chain)
                        ModeRow(stringResource(R.string.proof_mode_satellite), modes.satellite)
                        ModeRow(stringResource(R.string.proof_mode_registry), modes.registry)
                    }
                }
            }
        }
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
        StatusChip(integrationModeText(mode).resolve(), tone = integrationModeTone(mode).toChipTone())
    }
}

@Composable
private fun PublicVerificationSummary(verification: JsonElement?) {
    val scalarRows = verificationScalarRows(verification)
    val checks = parseVerificationChecks(verification)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.proof_micro_checks), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (scalarRows.isEmpty() && verification == null) {
            Text(
                stringResource(R.string.proof_checks_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (scalarRows.isNotEmpty() || checks.isNotEmpty()) {
            GroupSheet {
                scalarRows.forEachIndexed { index, row ->
                    SheetDefRow(row.label, row.value, divider = index > 0, valueColor = honestToneColor(row.tone))
                }
                checks.forEachIndexed { index, check ->
                    Column(
                        modifier = Modifier.fillMaxWidth().sheetRow(index > 0 || scalarRows.isNotEmpty()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(check.label.resolve(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            StatusChip(check.status, tone = verificationStatusTone(check.status).toChipTone())
                        }
                        check.detail?.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** Error and status notices read as tone, not as coloured text of unknown weight. */
@Composable
private fun LookupNoticeRow(text: String, tone: ChipTone, divider: Boolean) {
    val colors = MaterialTheme.colorScheme
    val accent = when (tone) {
        ChipTone.POSITIVE -> colors.primary
        ChipTone.WARNING -> colors.tertiary
        ChipTone.ERROR -> colors.error
        ChipTone.NEUTRAL -> colors.onSurfaceVariant
    }
    Row(
        modifier = Modifier.fillMaxWidth().sheetRow(divider),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.padding(top = 5.dp).size(7.dp).background(accent, CircleShape))
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = if (tone == ChipTone.ERROR) colors.error else colors.onSurfaceVariant,
        )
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

private fun sharePublicLink(context: Context, url: String, chooserTitle: String, subject: String) {
    runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, url)
        }
        context.startActivity(Intent.createChooser(send, chooserTitle))
    }
}
