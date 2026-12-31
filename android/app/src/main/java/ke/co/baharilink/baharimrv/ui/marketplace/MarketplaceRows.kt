package ke.co.baharilink.baharimrv.ui.marketplace

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.resolve
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ke.co.baharilink.baharimrv.data.remote.ForwardOrderDto
import ke.co.baharilink.baharimrv.data.remote.HoldingDto
import ke.co.baharilink.baharimrv.data.remote.ListingDto
import ke.co.baharilink.baharimrv.data.remote.OrderDto
import ke.co.baharilink.baharimrv.data.remote.PaymentOrderStatusDto
import ke.co.baharilink.baharimrv.data.remote.PurchaseReceiptDto
import ke.co.baharilink.baharimrv.data.remote.PurchaseResultDto
import ke.co.baharilink.baharimrv.data.remote.ResaleListingDto
import ke.co.baharilink.baharimrv.data.remote.RetirementResultDto
import ke.co.baharilink.baharimrv.domain.SharedDownload
import ke.co.baharilink.baharimrv.domain.integrationModeText
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.MicroLabel
import ke.co.baharilink.baharimrv.ui.components.NavyLedgerCard
import ke.co.baharilink.baharimrv.ui.components.SheetDefRow
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.StatusDot
import ke.co.baharilink.baharimrv.ui.components.VerifiedBadge
import ke.co.baharilink.baharimrv.ui.components.chainNetworkLabel
import ke.co.baharilink.baharimrv.ui.components.formatAmount
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.formatPrice
import ke.co.baharilink.baharimrv.ui.components.groupThousands
import ke.co.baharilink.baharimrv.ui.components.hairlineTop
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.stateTone

/**
 * The buyer half of the old CreditsScreen, relocated rather than rewritten: each row was the
 * seller screen's marketplace furniture and now serves the Marketplace destination. Bodies are
 * unchanged except where noted, and the credits surface imports them from here so there is
 * still exactly one definition of each.
 */

/** Navy is reserved for financial and proof surfaces, which is what three of these rows are. */
internal val NavyEmerald = Color(0xFF71DBB9)
internal val NavyMuted = Color(0xFFB4C9DA)
internal val NavyLine = Color(0xFF2A4356)

/** Tabular figures so tonnage and money align down a column (mirrors the private helper inside Common.kt). */
internal val TabularFigures = TextStyle(fontFeatureSettings = "tnum")

@Composable
internal fun SheetColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** One line of the notice region: a tone dot and the server's or the ViewModel's own words. */
@Composable
internal fun NoticeLine(text: String, tone: ChipTone, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val accent = when (tone) {
        ChipTone.POSITIVE -> colors.primary
        ChipTone.WARNING -> colors.tertiary
        ChipTone.ERROR -> colors.error
        ChipTone.NEUTRAL -> colors.onSurfaceVariant
    }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.padding(top = 5.dp).size(7.dp).background(accent, CircleShape))
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = if (tone == ChipTone.NEUTRAL) colors.onSurfaceVariant else accent,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun NoticeRow(text: String, tone: ChipTone, divider: Boolean) {
    NoticeLine(text, tone, Modifier.fillMaxWidth().sheetRow(divider))
}

/** A sheet-opening row that says what the sheet does before it is tapped. Keeps the 48 dp target. */
@Composable
internal fun ActionRow(label: String, detail: String, divider: Boolean = true, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .sheetRow(divider),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun NavyKeyValue(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = NavyMuted, modifier = Modifier.weight(1f))
        Spacer(Modifier.size(8.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * One listing per hairline row. The row is the only action target — `onSelect` fires with the same
 * arguments and opens the same sheet the removed button did, and `onClickLabel` keeps "Buy credits"
 * as the accessible name of the action.
 */
@Composable
internal fun ListingRow(listing: ListingDto, selected: Boolean, divider: Boolean, onSelect: () -> Unit) {
    // Filed finding, kept as the code has it: the badge fires on ACTIVE as well as VERIFIED.
    val registryVerified = listing.registry.status.uppercase().contains("VERIFIED") ||
        listing.registry.status.uppercase().contains("ACTIVE")
    val (priceValue, priceUnit) = splitPrice(formatPrice(listing.pricePerTonne), listing.pricePerTonne.currency)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.market_title_buy_credits), role = Role.Button, onClick = onSelect)
            .sheetRow(divider),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                listing.projectName,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Only registry status keeps a colour: it is the field that changes whether a buyer proceeds.
            StatusDot(listing.registry.status, tone = stateTone(listing.registry.status))
            if (registryVerified) VerifiedBadge()
        }
        Text(
            stringResource(R.string.market_row_listing_meta, listing.vintage, listing.registry.name, listing.productType, groupThousands(listing.availableTonnes)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.market_row_batch_word), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        listing.batchId,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(chainNetworkLabel(listing.mode), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.market_col_price_per_tco2e),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                )
                Text(
                    priceValue,
                    style = MaterialTheme.typography.titleLarge.merge(TabularFigures),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.End,
                )
                priceUnit?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (listing.coBenefits.isNotEmpty()) {
            Text(
                stringResource(R.string.market_row_cobenefits, listing.coBenefits.joinToString(" · ")),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (selected) Text(stringResource(R.string.market_row_selected_listing), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * Splits a rendered price into the figure and the currency token the server sent, so the figure can be
 * grouped and right-aligned. The strings themselves are never edited: an unmatched suffix is returned whole.
 */
internal fun splitPrice(display: String, currency: String): Pair<String, String?> {
    val suffix = " $currency"
    return if (currency.isNotBlank() && display.endsWith(suffix)) {
        groupThousands(display.removeSuffix(suffix)) to currency
    } else {
        groupThousands(display) to null
    }
}

/**
 * Held tonnes on the right; adapter mode and reconciliation as words, because both are returned and
 * were unread. The serial range the custody record carries is now printed too, and the transfer and
 * retire actions are optional so a screen can offer only what its caller can authorise.
 */
@Composable
internal fun HoldingRow(
    holding: HoldingDto,
    divider: Boolean,
    onTransfer: (() -> Unit)? = null,
    onRetire: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth().sheetRow(divider),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                holding.projectName,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${groupThousands(holding.ownedTonnes)} tCO2e",
                style = MaterialTheme.typography.bodyLarge.merge(TabularFigures),
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.End,
            )
        }
        Text(
            stringResource(
                R.string.market_row_holding_meta,
                holding.vintage,
                holding.registryName,
                integrationModeText(holding.adapterMode).resolve(),
            ) + " · " +
                if (holding.reconciled) stringResource(R.string.market_reconciled) else stringResource(R.string.market_not_reconciled),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(R.string.market_row_serial_range, holding.serialStart.ifBlank { stringResource(R.string.market_unavailable) }, holding.serialEnd.ifBlank { stringResource(R.string.market_unavailable) }),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (onTransfer != null || onRetire != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                onTransfer?.let {
                    TextButton(onClick = it, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.market_action_transfer)) }
                }
                onRetire?.let {
                    TextButton(onClick = it, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.market_action_retire)) }
                }
            }
        }
    }
}

/** Order status stays the server's own enum with the canonical tone — no friendlier paraphrase. */
@Composable
internal fun OrderRow(
    order: OrderDto,
    divider: Boolean,
    onReceipt: (() -> Unit)? = null,
    receiptWorking: Boolean = false,
) {
    Column(
        modifier = Modifier.fillMaxWidth().sheetRow(divider),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    order.projectName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${order.vintage} · ${groupThousands(order.quantityTonnes)} tCO2e",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                formatAmount(order.total),
                style = MaterialTheme.typography.bodyLarge.merge(TabularFigures),
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.End,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(order.status, tone = stateTone(order.status))
            Text(
                formatInstant(order.createdAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (onReceipt != null) {
                TextButton(
                    onClick = onReceipt,
                    enabled = !receiptWorking,
                    modifier = Modifier.height(48.dp),
                ) { Text(if (receiptWorking) stringResource(R.string.market_action_loading) else stringResource(R.string.market_label_receipt)) }
            }
        }
    }
}

/**
 * The order the server just answered. Nothing here asserts settlement: an unpaid order keeps its
 * `pending_payment` status and its own warning tone, and the checkout link is the server's.
 */
@Composable
internal fun PurchaseReceipt(
    result: PurchaseResultDto,
    paymentStatus: PaymentOrderStatusDto?,
    paymentNotice: UiText?,
    checkingPayment: Boolean,
    onCheckPayment: () -> Unit,
) {
    val context = LocalContext.current
    GroupSheet {
        Row(
            modifier = Modifier.fillMaxWidth().sheetRow(divider = false),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(if (paymentAwaitsVerification(result.status)) stringResource(R.string.market_row_payment_pending) else stringResource(R.string.market_row_order_response), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusChip(result.status, tone = stateTone(result.status))
        }
        SheetDefRow(stringResource(R.string.market_label_quantity), "${groupThousands(result.quantityTonnes)} t")
        SheetDefRow(stringResource(R.string.market_label_total), formatAmount(result.total))
        result.paymentProvider?.let { SheetDefRow(stringResource(R.string.market_label_payment_provider), it) }
        result.batchId.takeIf { it.isNotBlank() }?.let { SheetDefRow(stringResource(R.string.market_label_batch), it, monospace = true) }
        result.custodyReference?.let { SheetDefRow(stringResource(R.string.market_label_custody_reference), it, monospace = true) }
        result.settlementReference?.let { SheetDefRow(stringResource(R.string.market_label_settlement_reference), it, monospace = true) }

        if (paymentAwaitsVerification(result.status)) {
            Column(
                modifier = Modifier.fillMaxWidth().sheetRow(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                result.checkoutUrl?.takeIf { it.isNotBlank() }?.let { url ->
                    Button(
                        onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) { Text(stringResource(R.string.market_action_open_stripe)) }
                } ?: Text(
                    stringResource(R.string.market_note_stk_prompt),
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(
                    onClick = onCheckPayment,
                    enabled = !checkingPayment,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text(if (checkingPayment) stringResource(R.string.market_action_checking) else stringResource(R.string.market_action_check_payment)) }
            }
        }
        paymentStatus?.let { ps ->
            Column(
                modifier = Modifier.fillMaxWidth().sheetRow(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        stringResource(R.string.market_label_provider_status),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    StatusDot(ps.status, tone = stateTone(ps.status))
                }
                ps.providerReceipt?.let {
                    Text(stringResource(R.string.market_label_receipt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
                ps.failureReason?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        // The check-result sentence replaces a detail the order response carried, as it always did.
        (paymentNotice?.resolve() ?: result.detail)?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().sheetRow(),
            )
        }
    }
}

@Composable
internal fun RetirementCertificate(result: RetirementResultDto) {
    val context = LocalContext.current
    NavyLedgerCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.market_title_retirement_certificate), style = MaterialTheme.typography.labelMedium, color = NavyMuted, modifier = Modifier.weight(1f))
            StatusChip(result.status, tone = stateTone(result.status))
        }
        // The retired quantity is the figure the certificate exists to state, so it leads the panel.
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                groupThousands(result.quantityTonnes),
                style = MaterialTheme.typography.headlineMedium.merge(TabularFigures),
                fontWeight = FontWeight.Bold,
                color = NavyEmerald,
            )
            Text(stringResource(R.string.market_fig_tco2e_retired), style = MaterialTheme.typography.titleSmall, color = NavyMuted)
        }
        NavyKeyValue(stringResource(R.string.market_label_batch), result.batchId)
        result.registrySerialReference?.let { NavyKeyValue(stringResource(R.string.market_label_registry_serial), it) }
        result.registryCertificateReference?.let { NavyKeyValue(stringResource(R.string.market_label_registry_certificate), it) }
        result.chainReference?.let { NavyKeyValue(stringResource(R.string.market_label_chain_reference), it) }
        result.chainNetwork?.let { NavyKeyValue(stringResource(R.string.market_label_ledger), chainNetworkLabel(it)) }
        result.retiredAt?.let { NavyKeyValue(stringResource(R.string.market_label_retired), formatInstant(it)) }
        NavyKeyValue(stringResource(R.string.market_label_integration), chainNetworkLabel(result.mode))
        result.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        // Footnote 1: the explorer target is unchanged, the row now opens it.
        result.explorerUrl?.let { url ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.extraSmall)
                    .clickable(role = Role.Button) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    }
                    .padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(stringResource(R.string.market_label_explorer), style = MaterialTheme.typography.labelSmall, color = NavyMuted)
                Text(
                    url,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // Footnote 2: kept verbatim — the split is a literal in the code, not a value from `result`.
        Column(
            modifier = Modifier.fillMaxWidth().hairlineTop(NavyLine).padding(top = 11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                stringResource(R.string.market_label_revenue_split),
                style = MaterialTheme.typography.labelSmall,
                color = NavyMuted,
            )
            Text(
                stringResource(R.string.market_note_revenue_split_values),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
    // The certificate states its own limits. Each row is a claim plus where that claim actually
    // comes from, so a chain reference on a sandbox ledger can never read as a verification.
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MicroLabel(stringResource(R.string.market_group_what_this_proves))
        GroupSheet {
            ProofClaimRow(stringResource(R.string.market_claim_tonnes_retired), stringResource(R.string.market_server_returned), ChipTone.POSITIVE, divider = false)
            val registry = !result.registrySerialReference.isNullOrBlank() &&
                !result.registryCertificateReference.isNullOrBlank()
            ProofClaimRow(
                stringResource(R.string.market_claim_registry_hash),
                if (registry) stringResource(R.string.market_server_returned) else stringResource(R.string.market_not_returned),
                if (registry) ChipTone.POSITIVE else ChipTone.NEUTRAL,
            )
            val anchored = !result.chainReference.isNullOrBlank()
            ProofClaimRow(
                stringResource(R.string.market_claim_chain_reference),
                if (anchored) chainNetworkLabel(result.chainNetwork) else stringResource(R.string.market_not_anchored),
                if (anchored) ChipTone.WARNING else ChipTone.NEUTRAL,
            )
            ProofClaimRow(
                stringResource(R.string.market_claim_no_satellite),
                stringResource(R.string.market_claim_not_shown),
                ChipTone.ERROR,
            )
        }
        Text(
            stringResource(R.string.market_note_retirement_fact),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun ProofClaimRow(claim: String, source: String, tone: ChipTone, divider: Boolean = true) {
    Row(
        modifier = Modifier.fillMaxWidth().sheetRow(divider = divider),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(claim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        StatusChip(source, tone = tone)
    }
}

/**
 * The purchase receipt as the server renders it. Navy because it is a proof surface, and because
 * the settlement reference and payment mode are the two fields that decide whether the tonnes are
 * actually this account's.
 */
@Composable
internal fun PurchaseReceiptDocument(
    receipt: PurchaseReceiptDto,
    downloaded: SharedDownload?,
    onDownload: () -> Unit,
    onOpen: (SharedDownload) -> Unit,
    onShare: (SharedDownload) -> Unit,
    onDismiss: () -> Unit,
) {
    NavyLedgerCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.market_title_purchase_receipt), style = MaterialTheme.typography.labelMedium, color = NavyMuted, modifier = Modifier.weight(1f))
            StatusChip(receipt.status, tone = stateTone(receipt.status))
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                groupThousands(receipt.quantityTonnes),
                style = MaterialTheme.typography.headlineMedium.merge(TabularFigures),
                fontWeight = FontWeight.Bold,
                color = NavyEmerald,
            )
            Text(stringResource(R.string.market_fig_tco2e_purchased), style = MaterialTheme.typography.titleSmall, color = NavyMuted)
        }
        NavyKeyValue(stringResource(R.string.market_label_project), receipt.projectName)
        NavyKeyValue(stringResource(R.string.market_label_registry), receipt.registryName)
        NavyKeyValue(stringResource(R.string.market_label_issuance), receipt.registryIssuanceId.ifBlank { stringResource(R.string.market_not_returned) })
        NavyKeyValue(stringResource(R.string.market_label_vintage), receipt.vintage.toString())
        NavyKeyValue(stringResource(R.string.market_label_serial_range), receipt.serialRange.ifBlank { stringResource(R.string.market_not_returned) })
        NavyKeyValue(stringResource(R.string.market_label_total), formatAmount(receipt.total))
        NavyKeyValue(
            stringResource(R.string.market_label_payment_mode),
            integrationModeText(receipt.paymentMode).resolve(),
        )
        NavyKeyValue(stringResource(R.string.market_label_settlement), receipt.settlementReference.ifBlank { stringResource(R.string.market_not_returned) })
        NavyKeyValue(stringResource(R.string.market_label_purchase), receipt.purchaseId)
        NavyKeyValue(stringResource(R.string.market_label_issued), formatInstant(receipt.issuedAt))
        receipt.notice.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Column(
            modifier = Modifier.fillMaxWidth().hairlineTop(NavyLine).padding(top = 11.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = onDownload, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text(stringResource(R.string.market_action_download_pdf))
            }
            downloaded?.let { item ->
                Text(item.descriptionText.resolve(), style = MaterialTheme.typography.bodySmall, color = NavyEmerald)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onOpen(item) }, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.market_action_open)) }
                    TextButton(onClick = { onShare(item) }, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.market_action_share)) }
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.market_action_close_receipt)) }
        }
    }
}

/** A pre-issuance reservation. Gross amount and status are the server's strings, printed whole. */
@Composable
internal fun ForwardOrderRow(
    order: ForwardOrderDto,
    divider: Boolean,
    cancelling: Boolean,
    onCancel: (() -> Unit)?,
) {
    Column(
        modifier = Modifier.fillMaxWidth().sheetRow(divider),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.market_label_forward_reservation),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "${groupThousands(order.quantity)} tCO2e · ${groupThousands(order.unitPrice)} ${order.currency}/t",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                "${groupThousands(order.grossAmount)} ${order.currency}",
                style = MaterialTheme.typography.bodyLarge.merge(TabularFigures),
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.End,
            )
        }
        Text(
            stringResource(R.string.market_row_batch_ref, order.batchId),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // The server returns no notes as an absent field, not as an empty string.
        order.notes?.takeIf { it.isNotBlank() }?.let { note ->
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(order.status, tone = stateTone(order.status))
            Text(
                formatInstant(order.createdAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            // Only the server's `reserved` orders can be cancelled; anything else shows no control.
            if (onCancel != null && forwardCancelEligible(order.status)) {
                TextButton(
                    onClick = onCancel,
                    enabled = !cancelling,
                    modifier = Modifier.height(48.dp),
                ) { Text(if (cancelling) stringResource(R.string.market_action_cancelling) else stringResource(R.string.market_action_cancel)) }
            }
        }
    }
}

/** Another account's custody, listed for information only: this device cannot buy a resale. */
@Composable
internal fun ResaleListingRow(resale: ResaleListingDto, divider: Boolean) {
    val (priceValue, priceUnit) = splitPrice(formatPrice(resale.pricePerTonne), resale.pricePerTonne.currency)
    Column(
        modifier = Modifier.fillMaxWidth().sheetRow(divider),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    resale.projectName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.market_row_resale_meta, resale.vintage, resale.registryName, groupThousands(resale.availableTonnes), groupThousands(resale.quantityTonnes)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    priceValue,
                    style = MaterialTheme.typography.bodyLarge.merge(TabularFigures),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.End,
                )
                priceUnit?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(resale.status, tone = stateTone(resale.status))
            Text(
                chainNetworkLabel(resale.mode),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
