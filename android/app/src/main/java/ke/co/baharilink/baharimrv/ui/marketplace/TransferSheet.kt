package ke.co.baharilink.baharimrv.ui.marketplace

import ke.co.baharilink.baharimrv.R
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ke.co.baharilink.baharimrv.data.remote.HoldingDto
import ke.co.baharilink.baharimrv.ui.components.ContextHeader

/** The four values one custody transfer needs, in the shape both call sites can build them from. */
internal data class TransferForm(
    val batchId: String,
    val recipientEmail: String,
    val quantity: String,
    val password: String,
    val working: Boolean,
)

/**
 * Custody transfer to another registered account, shared by the seller desk and the marketplace.
 *
 * The server authorises a transfer from the custody on the calling account rather than from a role,
 * so both a manager registering batches and a buyer holding tonnes need it. One sheet for both, so the
 * field set, the step-up wording and the submit gate cannot drift apart between the two surfaces.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TransferCreditsSheet(
    form: TransferForm,
    onBatchId: (String) -> Unit,
    onRecipientEmail: (String) -> Unit,
    onQuantity: (String) -> Unit,
    onPassword: (String) -> Unit,
    onSubmit: () -> Unit,
    onClose: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onClose) {
        SheetColumn {
            ContextHeader(
                title = stringResource(R.string.market_title_transfer),
                subtitle = stringResource(R.string.market_subtitle_transfer),
                trailing = {
                    TextButton(onClick = onClose, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.market_close)) }
                },
            )
            OutlinedTextField(
                value = form.batchId,
                onValueChange = onBatchId,
                label = { Text(stringResource(R.string.market_field_batch_id)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = form.recipientEmail,
                onValueChange = onRecipientEmail,
                label = { Text(stringResource(R.string.market_field_recipient_email)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = form.quantity,
                onValueChange = onQuantity,
                label = { Text(stringResource(R.string.market_field_quantity_tco2e)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = form.password,
                onValueChange = onPassword,
                label = { Text(stringResource(R.string.market_field_password)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = onSubmit,
                // The server needs all four; an incomplete form is disabled rather than guessed at.
                enabled = !form.working && form.batchId.isNotBlank() && form.recipientEmail.isNotBlank() &&
                    form.quantity.isNotBlank() && form.password.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text(if (form.working) stringResource(R.string.market_action_sending) else stringResource(R.string.market_action_send_transfer)) }
            Text(
                stringResource(R.string.market_note_transfer_password),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The tonnage a holding supplies to a transfer, with no arithmetic on this device. The server caps a
 * transfer at what this account holds, so the holding's own figure is the honest starting value.
 */
data class TransferPrefill(val batchId: String, val quantityTonnes: String, val label: String)

fun transferPrefill(holding: HoldingDto): TransferPrefill = TransferPrefill(
    batchId = holding.batchId.trim(),
    quantityTonnes = holding.ownedTonnes.trim(),
    label = "${holding.projectName.trim()} · ${holding.vintage.trim()}",
)
