package ke.co.baharilink.baharimrv.ui.wallet

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
import ke.co.baharilink.baharimrv.data.remote.AllocationDto
import ke.co.baharilink.baharimrv.data.remote.AmountDto
import ke.co.baharilink.baharimrv.data.remote.DocumentDto
import ke.co.baharilink.baharimrv.data.remote.ProjectPayoutsDto
import ke.co.baharilink.baharimrv.data.remote.ReconciliationDto
import ke.co.baharilink.baharimrv.data.remote.WalletDto
import ke.co.baharilink.baharimrv.data.remote.WalletEntryDto
import ke.co.baharilink.baharimrv.data.remote.WithdrawalDto
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.ContextHeader
import ke.co.baharilink.baharimrv.ui.components.Disclosure
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.FigureCell
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.KeyValue
import ke.co.baharilink.baharimrv.ui.components.LedgerCard
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.LoadingState
import ke.co.baharilink.baharimrv.ui.components.MicroLabel
import ke.co.baharilink.baharimrv.ui.components.NavyLedgerCard
import ke.co.baharilink.baharimrv.ui.components.SheetDefRow
import ke.co.baharilink.baharimrv.ui.components.SkeletonCard
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.StatusDot
import ke.co.baharilink.baharimrv.ui.components.chainNetworkLabel
import ke.co.baharilink.baharimrv.ui.components.formatAmount
import ke.co.baharilink.baharimrv.ui.components.formatInstant
import ke.co.baharilink.baharimrv.ui.components.groupThousands
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.stateTone
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.resolve

/** Tabular figures so money aligns down a column (mirrors the private helper inside Common.kt). */
private val TabularFigures = TextStyle(fontFeatureSettings = "tnum")

// Navy tokens from NavyLedgerCard — kept local so the financial panel stays legible.
private val NavyEmerald = Color(0xFF71DBB9)
private val NavyMuted = Color(0xFFB4C9DA)
private val NavyLine = Color(0xFF3D5B73)

@Composable
fun WalletScreen(viewModel: WalletViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // The balance panel carries the server-derivation disclaimer once a figure exists to qualify;
    // until then the project-ID card carries it so the sentence is never absent from the screen.
    val balancePanelVisible = state.wallet is LoadState.Success
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {

        // ── header ────────────────────────────────────────────────────────
        item {
            ContextHeader(
                title = stringResource(R.string.home_group_project_wallet),
                subtitle = if (state.projectId.isBlank()) stringResource(R.string.wallet_subtitle_empty)
                           else state.projectId,
                trailing = {
                    IconButton(onClick = viewModel::load, enabled = !state.working) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.wallet_cd_reload))
                    }
                },
            )
        }

        // ── project-ID input ──────────────────────────────────────────────
        item {
            LedgerCard(contentPadding = 12.dp) {
                if (!balancePanelVisible) {
                    Text(
                        stringResource(R.string.wallet_disclaimer),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    value = state.projectId,
                    onValueChange = viewModel::updateProjectId,
                    label = { Text(stringResource(R.string.home_field_project_id)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = viewModel::load,
                    enabled = !state.working,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text(stringResource(R.string.wallet_action_load))
                }
            }
        }

        // ── one notice region: tone carries recoverability ────────────────
        val notices = buildList<Pair<UiText, ChipTone>> {
            state.message?.let { add(it to ChipTone.POSITIVE) }
            state.error?.let { add(it to ChipTone.ERROR) }
        }
        if (notices.isNotEmpty()) {
            item {
                GroupSheet {
                    notices.forEachIndexed { index, notice ->
                        NoticeRow(notice.first.resolve(), notice.second, divider = index > 0)
                    }
                }
            }
        }

        // ── wallet content ────────────────────────────────────────────────
        when (val wallet = state.wallet) {
            LoadState.Loading -> item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(3) { SkeletonCard() }
                }
            }
            is LoadState.Error -> item { ErrorState(wallet.text, viewModel::load) }
            is LoadState.Success -> item { WalletContent(wallet.data, state, viewModel) }
            null -> Unit
        }

        state.payouts?.let { payouts ->
            item { ManagerPayoutsCard(payouts, state, viewModel) }
        }

        // ── reconciliation ────────────────────────────────────────────────
        when (val reconciliation = state.reconciliation) {
            is LoadState.Success -> item { ReconciliationCard(reconciliation.data) }
            else -> Unit
        }

        // ── documents ─────────────────────────────────────────────────────
        when (val documents = state.documents) {
            LoadState.Loading -> item { LoadingState(stringResource(R.string.wallet_loading_documents)) }
            is LoadState.Error -> item { ErrorState(documents.text, viewModel::load) }
            is LoadState.Success -> {
                if (documents.data.isNotEmpty()) {
                    item {
                        Disclosure(
                            title = stringResource(R.string.wallet_disclosure_financial),
                            trailingValue = documents.data.size.toString(),
                        ) {
                            GroupSheet {
                                documents.data.forEachIndexed { index, doc ->
                                    DocumentRow(
                                        doc,
                                        enabled = !state.working,
                                        divider = index > 0,
                                        onDownload = { viewModel.download(doc) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            null -> Unit
        }

        // ── footer note ───────────────────────────────────────────────────
        item {
            Text(
                stringResource(R.string.wallet_footer_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}


@Composable
private fun ManagerPayoutsCard(payouts: ProjectPayoutsDto, state: WalletUiState, viewModel: WalletViewModel) {
    val context = LocalContext.current
    var stripeCountry by remember { mutableStateOf("") }
    LedgerCard(contentPadding = 14.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(stringResource(R.string.wallet_payouts_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            StatusChip(text = stringResource(R.string.wallet_chip_mode, payouts.paymentMode), tone = if (payouts.paymentMode == "live") ChipTone.POSITIVE else ChipTone.NEUTRAL)
        }
        Text(
            stringResource(R.string.wallet_payouts_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (payouts.balances.isEmpty()) {
            Text(stringResource(R.string.wallet_payouts_empty), style = MaterialTheme.typography.bodySmall)
        }
        payouts.balances.forEach { b ->
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            KeyValue(stringResource(R.string.wallet_kv_earned, b.currency), formatAmount(b.earned))
            KeyValue(stringResource(R.string.wallet_kv_held, b.currency), formatAmount(b.heldOrWithdrawn))
            KeyValue(stringResource(R.string.wallet_kv_available, b.currency), formatAmount(b.available))
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
        Text(stringResource(R.string.wallet_destination_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            value = state.mpesaPhone,
            onValueChange = { v -> viewModel.update { it.copy(mpesaPhone = v) } },
            label = { Text(stringResource(R.string.wallet_field_mpesa_phone)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            onClick = viewModel::saveMpesaPhone,
            enabled = !state.payoutWorking,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) { Text(stringResource(R.string.wallet_action_save_phone)) }

        KeyValue(stringResource(R.string.wallet_kv_stripe_account), payouts.account.stripeAccountId ?: stringResource(R.string.wallet_not_connected), monospace = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusChip(text = if (payouts.account.stripePayoutsEnabled) stringResource(R.string.wallet_chip_payouts_enabled) else stringResource(R.string.wallet_chip_onboarding_incomplete), tone = if (payouts.account.stripePayoutsEnabled) ChipTone.POSITIVE else ChipTone.WARNING)
        }
        OutlinedTextField(
            value = stripeCountry,
            onValueChange = { v -> stripeCountry = v.uppercase().take(2) },
            label = { Text(stringResource(R.string.wallet_field_stripe_country)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            onClick = {
                viewModel.startStripeOnboarding(stripeCountry) { url ->
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                }
            },
            enabled = !state.payoutWorking,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) { Text(if (payouts.account.stripeAccountId == null) stringResource(R.string.wallet_action_stripe_setup) else stringResource(R.string.wallet_action_stripe_continue)) }

        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
        Text(stringResource(R.string.wallet_withdraw_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = state.withdrawRail == "mpesa",
                onClick = { viewModel.update { it.copy(withdrawRail = "mpesa") } },
                label = { Text(stringResource(R.string.market_label_mpesa_kes)) },
                enabled = !state.payoutWorking,
            )
            FilterChip(
                selected = state.withdrawRail == "stripe",
                onClick = { viewModel.update { it.copy(withdrawRail = "stripe") } },
                label = { Text(stringResource(R.string.wallet_rail_stripe)) },
                enabled = !state.payoutWorking,
            )
        }
        OutlinedTextField(
            value = state.withdrawAmount,
            onValueChange = { v -> viewModel.update { it.copy(withdrawAmount = v) } },
            label = { Text(if (state.withdrawRail == "mpesa") stringResource(R.string.wallet_field_amount_kes) else stringResource(R.string.wallet_field_amount_other)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.withdrawRail == "mpesa") {
            OutlinedTextField(
                value = state.withdrawPhone,
                onValueChange = { v -> viewModel.update { it.copy(withdrawPhone = v) } },
                label = { Text(stringResource(R.string.wallet_field_dest_phone)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = state.withdrawPassword,
            onValueChange = { v -> viewModel.update { it.copy(withdrawPassword = v) } },
            label = { Text(stringResource(R.string.wallet_field_password)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = viewModel::requestWithdrawal,
            enabled = !state.payoutWorking && state.withdrawAmount.isNotBlank() && state.withdrawPassword.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) { Text(if (state.payoutWorking) stringResource(R.string.wallet_action_processing) else stringResource(R.string.wallet_action_withdraw)) }

        if (state.withdrawals.isNotEmpty()) {
            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
            Text(stringResource(R.string.wallet_history_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            state.withdrawals.take(20).forEach { w ->
                WithdrawalRow(w)
            }
        }
    }
}

@Composable
private fun WithdrawalRow(w: WithdrawalDto) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${w.amount} ${w.currency}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            StatusChip(text = w.status, tone = stateTone(w.status))
        }
        Text("${w.rail.uppercase()} · ${formatInstant(w.createdAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        w.providerReceipt?.takeIf { it.isNotBlank() }?.let {
            Text(stringResource(R.string.wallet_receipt_line, it), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
        }
        w.failureReason?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Wallet content — mirrors the wallet frame: balance panel → streams → rule → ledger
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun WalletContent(wallet: WalletDto, state: WalletUiState, viewModel: WalletViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {

        // ── available-balance hero (navy = the financial surface) ─────────
        NavyLedgerCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Default.AccountBalanceWallet,
                    contentDescription = null,
                    tint = NavyEmerald,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    stringResource(R.string.wallet_available_balance),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            // Community share is the headline figure; formatAmount output is untouched.
            Text(
                groupThousands(formatAmount(wallet.balances.communityShare)),
                style = MaterialTheme.typography.headlineMedium.merge(TabularFigures),
                fontWeight = FontWeight.Bold,
                color = NavyEmerald,
            )

            NavyField(stringResource(R.string.wallet_field_ledger), chainNetworkLabel(wallet.mode))
            wallet.lastImportedAt?.let { ts -> NavyField(stringResource(R.string.wallet_field_last_import), formatInstant(ts)) }

            Text(
                stringResource(R.string.wallet_disclaimer),
                style = MaterialTheme.typography.bodySmall,
                color = NavyMuted,
            )

            OutlinedButton(
                onClick = viewModel::load,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = MaterialTheme.shapes.extraSmall,
                border = BorderStroke(1.dp, NavyLine),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = NavyEmerald,
                    containerColor = Color.Transparent,
                ),
            ) {
                Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.wallet_action_refresh), style = MaterialTheme.typography.labelMedium)
            }
        }

        // ── revenue streams: one three-column figure block ────────────────
        Section(stringResource(R.string.wallet_section_streams)) {
            StreamsLedger(wallet)
        }

        // ── revenue rule: bar first, amounts itemised under it ────────────
        wallet.revenueRule?.let { rule ->
            Section(stringResource(R.string.wallet_section_rule)) {
                GroupSheet {
                    Row(
                        modifier = Modifier.fillMaxWidth().sheetRow(divider = false),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            rule.label,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        // The split readout stays visible: the bar draws it when the percents parse.
                        val split = rule.allocations.takeIf { it.isNotEmpty() }
                            ?.joinToString("/") { it.percent }
                            ?: "${rule.communityPercent}%"
                        Text(
                            split,
                            style = MaterialTheme.typography.labelMedium.merge(TabularFigures),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (rule.allocations.isNotEmpty()) {
                        AllocationBar(rule.allocations, divider = true)
                        Text(
                            stringResource(R.string.wallet_alloc_legend),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 11.dp),
                        )
                        rule.allocations.forEach { allocation ->
                            SheetDefRow(
                                label = "${allocation.label} (${allocation.percent}%)",
                                value = formatAmount(allocation.amount),
                            )
                        }
                    }
                    SheetDefRow(stringResource(R.string.wallet_field_rule_id), rule.id, monospace = true)
                    rule.effectiveFrom?.let { SheetDefRow(stringResource(R.string.wallet_field_effective), formatInstant(it)) }
                }
            }
        }

        // ── audit ledger: hairline rows, direction from the server value ──
        if (wallet.entries.isNotEmpty()) {
            Section(stringResource(R.string.wallet_section_ledger, wallet.entries.size)) {
                GroupSheet {
                    wallet.entries.forEachIndexed { index, entry ->
                        EntryRow(entry, divider = index > 0)
                    }
                }
            }
        }
    }
}

/** Section label plus its content, replacing the stack of equal-weight cards. */
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MicroLabel(title)
        content()
    }
}

@Composable
private fun NavyField(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = NavyMuted, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodySmall.merge(TabularFigures),
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.25f),
        )
    }
}

/** Tourism / carbon sales / community share — three columns, each naming its own source. */
@Composable
private fun StreamsLedger(wallet: WalletDto) {
    val shape = MaterialTheme.shapes.small
    val line = MaterialTheme.colorScheme.outlineVariant
    val tourism = wallet.balances.tourismContributions
    val carbon = wallet.balances.carbonCreditSales
    val community = wallet.balances.communityShare
    val communityLabel = wallet.revenueRule?.communityPercent
        ?.let { stringResource(R.string.home_wallet_community_share_pct, it) }
        ?: stringResource(R.string.home_wallet_community_share)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, line, shape),
    ) {
        StreamCell(stringResource(R.string.wallet_stream_tourism), tourism, modifier = Modifier.weight(1f).padding(14.dp))
        Box(Modifier.width(1.dp).fillMaxHeight().background(line))
        StreamCell(stringResource(R.string.wallet_stream_carbon), carbon, modifier = Modifier.weight(1f).padding(14.dp))
        Box(Modifier.width(1.dp).fillMaxHeight().background(line))
        StreamCell(communityLabel, community, modifier = Modifier.weight(1f).padding(14.dp))
    }
}

@Composable
private fun StreamCell(label: String, amount: AmountDto?, modifier: Modifier = Modifier) {
    val display = formatAmount(amount)
    // The currency moves to the source line so the figure stays groupable; formatAmount is untouched.
    val currency = amount?.currency
    FigureCell(
        label = label,
        value = currency?.let { groupThousands(display.removeSuffix(" $it")) } ?: display,
        source = currency?.let { stringResource(R.string.wallet_source_server, it) } ?: stringResource(R.string.wallet_source_missing),
        absent = amount == null,
        modifier = modifier,
    )
}

/** The bar is rule.allocations' own percentages, drawn as weights; nothing is computed. */
@Composable
private fun AllocationBar(allocations: List<AllocationDto>, divider: Boolean) {
    val weights = allocations.map { it.percent.toFloatOrNull() }
    val drawable = weights.isNotEmpty() && weights.all { it != null && it > 0f }
    val colors = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.secondary,
        MaterialTheme.colorScheme.surfaceVariant,
    )
    Column(
        modifier = Modifier.fillMaxWidth().sheetRow(divider),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (drawable) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(3.dp)),
            ) {
                allocations.forEachIndexed { index, allocation ->
                    if (index > 0) Spacer(Modifier.width(2.dp))
                    val weight = (allocation.percent.toFloatOrNull() ?: 0f).coerceAtLeast(0.01f)
                    Box(
                        Modifier
                            .weight(weight)
                            .fillMaxHeight()
                            .background(colors[index.coerceAtMost(colors.lastIndex)]),
                    )
                }
            }
        }
        // Each segment keeps its own number as words, so the bar never carries meaning alone.
        Text(
            allocations.joinToString(" · ") { "${it.label} ${it.percent}%" },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Ledger entry row — hairline, server-signed amount, one status dot
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun EntryRow(entry: WalletEntryDto, divider: Boolean) {
    // Direction comes from the sign of the server value only; the amount string itself is untouched.
    val debit = entry.amount.amount.trim().startsWith("-")
    Column(modifier = Modifier.fillMaxWidth().sheetRow(divider), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                entry.description,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                formatAmount(entry.amount),
                style = MaterialTheme.typography.bodyMedium.merge(TabularFigures),
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
                color = if (debit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                entryMeta(entry),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            entry.reference?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.End,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(entry.status, stateTone(entry.status))
            Text(
                formatInstant(entry.occurredAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun entryMeta(entry: WalletEntryDto): String =
    listOfNotNull(
        entry.kind.replace('_', ' ').takeIf { it.isNotBlank() },
        entry.source?.takeIf { it.isNotBlank() },
    ).joinToString(" · ")

// ─────────────────────────────────────────────────────────────────────────────
// Notices — tone carries recoverability, hairline instead of a card per message
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun NoticeRow(text: String, tone: ChipTone, divider: Boolean) {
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
            color = if (tone == ChipTone.NEUTRAL) colors.onSurfaceVariant else accent,
            modifier = Modifier.weight(1f),
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Reconciliation — two definition rows, mismatches stay visible
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ReconciliationCard(reconciliation: ReconciliationDto) {
    val isOk = reconciliation.status.equals("reconciled", ignoreCase = true) ||
               reconciliation.status.equals("ok", ignoreCase = true)
    Section(stringResource(R.string.wallet_section_reconciliation)) {
        GroupSheet {
            SheetDefRow(
                label = stringResource(R.string.plant_label_status),
                value = if (isOk) stringResource(R.string.wallet_reconciled_ok) else reconciliation.status,
                divider = false,
                valueColor = if (isOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            reconciliation.checkedAt?.let { ts ->
                SheetDefRow(
                    stringResource(R.string.wallet_field_checked),
                    if (isOk) stringResource(R.string.wallet_checked_no_mismatches, formatInstant(ts))
                    else formatInstant(ts),
                )
            }
            reconciliation.issues.forEach { issue ->
                Row(
                    modifier = Modifier.fillMaxWidth().sheetRow(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        issue.detail,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    StatusChip(issue.severity, tone = stateTone(issue.severity))
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Document row
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun DocumentRow(document: DocumentDto, enabled: Boolean, divider: Boolean, onDownload: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().sheetRow(divider),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                document.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val kind = document.kind?.let { "$it · " }.orEmpty()
            Text(
                stringResource(
                    R.string.wallet_doc_meta_line,
                    kind,
                    document.version ?: stringResource(R.string.plant_value_dash),
                    formatInstant(document.updatedAt),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        StatusChip(document.status, tone = stateTone(document.status))
        OutlinedButton(
            onClick = onDownload,
            enabled = enabled,
            modifier = Modifier.height(48.dp),
        ) { Text(stringResource(R.string.plant_save)) }
    }
}
