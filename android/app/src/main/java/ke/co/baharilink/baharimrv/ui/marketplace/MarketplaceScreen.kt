package ke.co.baharilink.baharimrv.ui.marketplace

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.resolve
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.domain.openSharedFile
import ke.co.baharilink.baharimrv.domain.shareSharedFile
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.ContextHeader
import ke.co.baharilink.baharimrv.ui.components.Disclosure
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.LoadingState
import ke.co.baharilink.baharimrv.ui.components.MicroLabel
import ke.co.baharilink.baharimrv.ui.components.SelectChip
import ke.co.baharilink.baharimrv.ui.components.SheetDefRow
import ke.co.baharilink.baharimrv.ui.components.StatusDot
import ke.co.baharilink.baharimrv.ui.components.chainNetworkLabel
import ke.co.baharilink.baharimrv.ui.components.formatPrice
import ke.co.baharilink.baharimrv.ui.components.groupThousands
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.stateTone

/**
 * The carbon buyer's surface: registry-backed inventory with server filters, the tonnes this
 * account holds, its orders, forward reservations, and retirement from a holding.
 *
 * Everything here is a server fact. The list is whatever `/marketplace/listings` returns for the
 * applied filters, tonnage and price are printed as the strings the registry issued, and an empty
 * list is reported as empty rather than filled with sample rows. Money-bearing actions (purchase,
 * forward reservation, retirement) each ask for the password that mints the single-use step-up
 * ticket the server requires for that specific action.
 *
 * [onOpenActivity] is reserved for `AppRoot`'s project/activity wiring; this screen never invents a
 * route of its own, so an unwired callback simply keeps the buyer on the inventory list.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MarketplaceScreen(
    // Null when Marketplace is the role's start tab: a destination with nothing behind it
    // must not draw a back arrow that cannot go anywhere.
    onBack: (() -> Unit)? = null,
    onOpenActivity: (String) -> Unit = {},
    viewModel: MarketplaceViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showPurchaseSheet by rememberSaveable { mutableStateOf(false) }
    var showRetirementSheet by rememberSaveable { mutableStateOf(false) }
    var showTransferSheet by rememberSaveable { mutableStateOf(false) }
    var showForwardSheet by rememberSaveable { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        BahariAppBar(
            title = stringResource(R.string.nav_marketplace),
            subtitle = stringResource(R.string.market_group_inventory, sessionRoleLabel(state.roleCode).resolve()),
            onBack = onBack,
            actions = {
                IconButton(onClick = viewModel::load) {
                    Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.market_cd_reload))
                }
            },
        )

        val joiner = " " + stringResource(R.string.market_join_and) + " "
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(13.dp, 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ── one notice region: tone carries recoverability ──────────────
            val notices = buildList<Pair<UiText, ChipTone>> {
                state.message?.let { add(it to ChipTone.POSITIVE) }
                if (state.staleSections.isNotEmpty()) {
                    add(
                        UiText(R.string.market_stale_sections, listOf(state.staleSections.joinToString(joiner)))
                            to ChipTone.WARNING,
                    )
                }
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

            // ── the order response the server returned, until it is dismissed ──
            state.purchase?.let { purchase ->
                item {
                    PurchaseReceipt(purchase, state.paymentStatus, state.paymentNotice, state.checkingPayment, viewModel::checkPaymentStatus)
                }
            }

            // ── filters, mapped to the server's own query parameters ────────
            item { MicroLabel(stringResource(R.string.market_group_filter_inventory)) }
            item {
                GroupSheet {
                    Column(
                        modifier = Modifier.fillMaxWidth().sheetRow(divider = false),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = state.filters.search,
                            onValueChange = { value -> viewModel.setFilter { it.copy(search = value) } },
                            label = { Text(stringResource(R.string.market_field_search)) },
                            singleLine = true,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (state.projectOptions.isNotEmpty()) {
                            Text(stringResource(R.string.market_label_project), style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                state.projectOptions.forEach { option ->
                                    SelectChip(
                                        label = option.label,
                                        selected = state.filters.projectId == option.value,
                                        onClick = { viewModel.toggleProject(option.value) },
                                    )
                                }
                            }
                        }
                        if (state.productTypeOptions.isNotEmpty()) {
                            Text(stringResource(R.string.market_label_product_type), style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                state.productTypeOptions.forEach { option ->
                                    SelectChip(
                                        label = option,
                                        selected = state.filters.productType == option,
                                        onClick = { viewModel.toggleProductType(option) },
                                    )
                                }
                            }
                        }
                        if (state.vintageOptions.isNotEmpty()) {
                            Text(stringResource(R.string.market_label_vintage), style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                state.vintageOptions.forEach { option ->
                                    SelectChip(
                                        label = option,
                                        selected = state.filters.vintage == option,
                                        onClick = { viewModel.toggleVintage(option) },
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = state.filters.minPrice,
                                onValueChange = { value -> viewModel.setFilter { it.copy(minPrice = value) } },
                                label = { Text(stringResource(R.string.market_field_min_price)) },
                                singleLine = true,
                                isError = state.filterErrors["minPrice"] != null,
                                supportingText = { state.filterErrors["minPrice"]?.let { Text(it.resolve()) } },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = state.filters.maxPrice,
                                onValueChange = { value -> viewModel.setFilter { it.copy(maxPrice = value) } },
                                label = { Text(stringResource(R.string.market_field_max_price)) },
                                singleLine = true,
                                isError = state.filterErrors["maxPrice"] != null,
                                supportingText = { state.filterErrors["maxPrice"]?.let { Text(it.resolve()) } },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                onClick = viewModel::applyFilters,
                                enabled = !state.applyingFilters,
                                modifier = Modifier.height(48.dp),
                            ) { Text(if (state.applyingFilters) stringResource(R.string.market_action_applying) else stringResource(R.string.market_action_apply)) }
                            if (state.filters.isFiltered()) {
                                TextButton(onClick = viewModel::clearFilters, modifier = Modifier.height(48.dp)) {
                                    Text(stringResource(R.string.market_action_clear_count, state.filters.activeCount()))
                                }
                            }
                        }
                    }
                }
            }

            // ── inventory ──────────────────────────────────────────────────
            when (val listings = state.listings) {
                LoadState.Loading -> item { LoadingState(stringResource(R.string.market_loading_inventory)) }
                is LoadState.Error -> item { ErrorState(listings.text, viewModel::load) }
                is LoadState.Success -> {
                    if (listings.data.isEmpty()) {
                        if (state.filters.isFiltered()) {
                            item {
                                EmptyState(
                                    stringResource(R.string.market_empty_filtered_title),
                                    stringResource(R.string.market_empty_filtered_detail),
                                    actionLabel = stringResource(R.string.market_action_clear_filters),
                                    onAction = viewModel::clearFilters,
                                )
                            }
                        } else {
                            item { EmptyState(stringResource(R.string.market_empty_listings_title), stringResource(R.string.market_empty_listings_detail)) }
                        }
                    } else {
                        item { MicroLabel(stringResource(R.string.market_group_inventory, listings.data.size)) }
                        item {
                            GroupSheet {
                                listings.data.forEachIndexed { index, listing ->
                                    ListingRow(
                                        listing = listing,
                                        selected = state.selectedListing?.id == listing.id,
                                        divider = index > 0,
                                        onSelect = {
                                            viewModel.select(listing)
                                            showPurchaseSheet = true
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                null -> item { LoadingState(stringResource(R.string.market_loading_inventory)) }
            }

            // ── custody: what this account actually holds ──────────────────
            item { MicroLabel(stringResource(R.string.market_group_holdings, state.holdings.size)) }
            if (state.holdings.isEmpty()) {
                item {
                    EmptyState(
                        stringResource(R.string.market_empty_holdings_title),
                        stringResource(R.string.market_empty_holdings_detail),
                    )
                }
            } else {
                item {
                    GroupSheet {
                        state.holdings.forEachIndexed { index, holding ->
                            HoldingRow(
                                holding = holding,
                                divider = index > 0,
                                onTransfer = {
                                    viewModel.prefillTransfer(holding)
                                    showTransferSheet = true
                                },
                                onRetire = {
                                    viewModel.prefillRetirement(holding)
                                    showRetirementSheet = true
                                },
                            )
                        }
                    }
                }
                item {
                    Text(
                        stringResource(R.string.market_note_retirement_authorisation),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ── orders, each with its server-built receipt ─────────────────
            item { MicroLabel(stringResource(R.string.market_group_orders, state.orders.size)) }
            if (state.orders.isEmpty()) {
                item { EmptyState(stringResource(R.string.market_empty_orders_title), stringResource(R.string.market_empty_orders_detail)) }
            } else {
                item {
                    GroupSheet {
                        state.orders.forEachIndexed { index, order ->
                            OrderRow(
                                order = order,
                                divider = index > 0,
                                onReceipt = { viewModel.loadReceipt(order.id) },
                                receiptWorking = state.receiptWorkingId == order.id,
                            )
                        }
                    }
                }
            }

            // ── forward reservations ───────────────────────────────────────
            item { MicroLabel(stringResource(R.string.market_group_forward_reservations)) }
            when (val forward = state.forwardOrders) {
                LoadState.Loading -> item { LoadingState(stringResource(R.string.market_loading_forward)) }
                is LoadState.Error -> item { ErrorState(forward.text, viewModel::load) }
                is LoadState.Success -> {
                    if (forward.data.isEmpty()) {
                        item {
                            EmptyState(
                                stringResource(R.string.market_empty_forward_title),
                                stringResource(R.string.market_empty_forward_detail),
                            )
                        }
                    } else {
                        item {
                            GroupSheet {
                                forward.data.forEachIndexed { index, order ->
                                    ForwardOrderRow(
                                        order = order,
                                        divider = index > 0,
                                        cancelling = state.cancellingForwardId == order.id,
                                        onCancel = if (forwardCancelEligible(order.status)) {
                                            { viewModel.cancelForwardOrder(order.id) }
                                        } else {
                                            null
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                null -> item { LoadingState(stringResource(R.string.market_loading_forward)) }
            }

            // ── secondary market, offered by other holders ─────────────────
            item { MicroLabel(stringResource(R.string.market_group_secondary_market)) }
            when (val resales = state.resales) {
                LoadState.Loading -> item { LoadingState(stringResource(R.string.market_loading_resale)) }
                is LoadState.Error -> item { ErrorState(resales.text, viewModel::load) }
                is LoadState.Success -> {
                    if (resales.data.isEmpty()) {
                        item { EmptyState(stringResource(R.string.market_empty_resale_title), stringResource(R.string.market_empty_resale_detail)) }
                    } else {
                        item {
                            GroupSheet {
                                resales.data.forEachIndexed { index, resale ->
                                    ResaleListingRow(resale, divider = index > 0)
                                }
                            }
                        }
                    }
                }
                null -> item { LoadingState(stringResource(R.string.market_loading_resale)) }
            }

            // ── one action group: each row states what its sheet does ─────
            item {
                GroupSheet {
                    ActionRow(
                        label = stringResource(R.string.market_title_reserve_forward),
                        detail = if (state.reservableListings.isEmpty()) {
                            stringResource(R.string.market_action_forward_no_listing)
                        } else {
                            stringResource(R.string.market_action_forward_detail)
                        },
                        divider = false,
                    ) {
                        if (state.reservableListings.isEmpty()) {
                            viewModel.update {
                                it.copy(error = UiText(R.string.market_err_no_forward_offered))
                            }
                        } else {
                            viewModel.openForwardSheet()
                            showForwardSheet = true
                        }
                    }
                    ActionRow(
                        label = stringResource(R.string.market_action_retire_label),
                        detail = if (state.canRetire) {
                            stringResource(R.string.market_action_retire_chooses)
                        } else {
                            stringResource(R.string.market_action_retire_detail)
                        },
                    ) {
                        if (state.holdings.isEmpty()) {
                            viewModel.update {
                                it.copy(error = UiText(R.string.market_err_no_credits_held))
                            }
                        } else {
                            showRetirementSheet = true
                        }
                    }
                }
            }

            item {
                Disclosure(title = stringResource(R.string.market_disclosure_authorised_title)) {
                    Text(
                        stringResource(R.string.market_disclosure_authorised_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(R.string.market_disclosure_authorised_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Disclosure(title = stringResource(R.string.market_disclosure_pending_title)) {
                    Text(
                        stringResource(R.string.market_disclosure_pending_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    // ── purchase ──────────────────────────────────────────────────────────────
    val listing = state.selectedListing
    if (showPurchaseSheet && listing != null) {
        ModalBottomSheet(onDismissRequest = { showPurchaseSheet = false }) {
            SheetColumn {
                ContextHeader(
                    title = stringResource(R.string.market_title_buy_credits),
                    subtitle = "${listing.projectName} · ${listing.vintage}",
                    trailing = { TextButton(onClick = { showPurchaseSheet = false }, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.market_close)) } },
                )
                GroupSheet {
                    SheetDefRow(stringResource(R.string.market_label_price_per_tonne), formatPrice(listing.pricePerTonne), divider = false)
                    SheetDefRow(stringResource(R.string.market_label_available), "${groupThousands(listing.availableTonnes)} t")
                    SheetDefRow(stringResource(R.string.market_label_product), listing.productType)
                    SheetDefRow(stringResource(R.string.market_label_registry), "${listing.registry.name} · ${listing.registry.status}")
                    SheetDefRow(stringResource(R.string.market_label_batch), listing.batchId, monospace = true)
                    Row(
                        modifier = Modifier.fillMaxWidth().sheetRow(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            stringResource(R.string.market_label_ledger),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        StatusDot(chainNetworkLabel(listing.mode), tone = stateTone(listing.mode))
                    }
                }
                if (!state.canBuy) {
                    NoticeRow(
                        stringResource(R.string.market_notice_role_cannot_buy),
                        ChipTone.WARNING,
                        divider = false,
                    )
                }
                OutlinedTextField(
                    value = state.quantityTonnes,
                    onValueChange = { value -> viewModel.update { it.copy(quantityTonnes = value) } },
                    label = { Text(stringResource(R.string.market_label_tonnes)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.market_label_payment_method), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = state.paymentMethod == "mpesa",
                        onClick = { viewModel.update { it.copy(paymentMethod = "mpesa") } },
                        enabled = listing.pricePerTonne.currency.equals("KES", ignoreCase = true) && !state.working,
                        label = { Text(stringResource(R.string.market_label_mpesa_kes)) },
                    )
                    FilterChip(
                        selected = state.paymentMethod == "stripe",
                        onClick = { viewModel.update { it.copy(paymentMethod = "stripe") } },
                        enabled = !state.working,
                        label = { Text(stringResource(R.string.market_label_stripe)) },
                    )
                }
                if (state.paymentMethod == "mpesa") {
                    OutlinedTextField(
                        value = state.paymentPhone,
                        onValueChange = { value -> viewModel.update { it.copy(paymentPhone = value) } },
                        label = { Text(stringResource(R.string.market_field_mpesa_phone)) },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = state.password,
                    onValueChange = { value -> viewModel.update { it.copy(password = value) } },
                    label = { Text(stringResource(R.string.market_field_password)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        viewModel.purchase()
                        showPurchaseSheet = false
                    },
                    enabled = !state.working && state.quantityTonnes.isNotBlank() && state.password.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text(if (state.working) stringResource(R.string.market_action_sending_order) else stringResource(R.string.market_action_place_order)) }
                Text(
                    stringResource(R.string.market_note_payment_verified),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    // ── retirement ────────────────────────────────────────────────────────────
    if (showRetirementSheet) {
        ModalBottomSheet(onDismissRequest = { showRetirementSheet = false }) {
            SheetColumn {
                ContextHeader(
                    title = stringResource(R.string.market_title_retire_credits),
                    subtitle = stringResource(R.string.market_subtitle_retire_recorded),
                    trailing = { TextButton(onClick = { showRetirementSheet = false }, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.market_close)) } },
                )
                if (state.retirementLabel.isNotBlank()) {
                    NoticeRow(state.retirementLabel, ChipTone.NEUTRAL, divider = false)
                }
                OutlinedTextField(
                    value = state.retirementBatchId,
                    onValueChange = { value -> viewModel.update { it.copy(retirementBatchId = value) } },
                    label = { Text(stringResource(R.string.market_field_credit_batch_id)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.retirementQuantity,
                    onValueChange = { value -> viewModel.update { it.copy(retirementQuantity = value) } },
                    label = { Text(stringResource(R.string.market_label_tonnes)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.retirementReason,
                    onValueChange = { value -> viewModel.update { it.copy(retirementReason = value) } },
                    label = { Text(stringResource(R.string.market_field_retirement_reason)) },
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.retirementPassword,
                    onValueChange = { value -> viewModel.update { it.copy(retirementPassword = value) } },
                    label = { Text(stringResource(R.string.market_field_password)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        viewModel.retire()
                        showRetirementSheet = false
                    },
                    enabled = !state.working && state.retirementBatchId.isNotBlank() && state.retirementQuantity.isNotBlank() &&
                        state.retirementReason.isNotBlank() && state.retirementPassword.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text(if (state.working) stringResource(R.string.market_action_sending) else stringResource(R.string.market_action_retire)) }
            }
        }
    }

    // ── forward reservation ───────────────────────────────────────────────────
    if (showForwardSheet) {
        ModalBottomSheet(onDismissRequest = { showForwardSheet = false }) {
            SheetColumn {
                ContextHeader(
                    title = stringResource(R.string.market_title_reserve_forward),
                    subtitle = stringResource(R.string.market_subtitle_forward_reserve),
                    trailing = { TextButton(onClick = { showForwardSheet = false }, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.market_close)) } },
                )
                if (state.reservableListings.isEmpty()) {
                    NoticeRow(
                        stringResource(R.string.market_notice_no_forward_listing),
                        ChipTone.WARNING,
                        divider = false,
                    )
                } else {
                    Text(stringResource(R.string.market_label_forward_listing), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.reservableListings.forEach { option ->
                            SelectChip(
                                label = "${option.projectName} · ${option.vintage}",
                                selected = state.forwardListingId == option.id,
                                onClick = { viewModel.selectForwardListing(option.id) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = state.forwardQuantity,
                        onValueChange = { value -> viewModel.update { it.copy(forwardQuantity = value) } },
                        label = { Text(stringResource(R.string.market_field_tonnes_to_reserve)) },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = state.forwardNotes,
                        onValueChange = { value -> viewModel.update { it.copy(forwardNotes = value) } },
                        label = { Text(stringResource(R.string.market_field_notes_seller)) },
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = state.forwardPassword,
                        onValueChange = { value -> viewModel.update { it.copy(forwardPassword = value) } },
                        label = { Text(stringResource(R.string.market_field_password)) },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            viewModel.createForwardOrder()
                            showForwardSheet = false
                        },
                        enabled = !state.forwardWorking && state.forwardListingId.isNotBlank() &&
                            state.forwardQuantity.isNotBlank() && state.forwardPassword.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) { Text(if (state.forwardWorking) stringResource(R.string.market_action_reserving) else stringResource(R.string.market_action_reserve_tonnes)) }
                    Text(
                        stringResource(R.string.market_note_forward_gross),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (showTransferSheet) {
        TransferCreditsSheet(
            form = TransferForm(
                batchId = state.transferBatchId,
                recipientEmail = state.transferRecipientEmail,
                quantity = state.transferQuantity,
                password = state.transferPassword,
                working = state.transferring,
            ),
            onBatchId = { v -> viewModel.update { it.copy(transferBatchId = v) } },
            onRecipientEmail = { v -> viewModel.update { it.copy(transferRecipientEmail = v) } },
            onQuantity = { v -> viewModel.update { it.copy(transferQuantity = v) } },
            onPassword = { v -> viewModel.update { it.copy(transferPassword = v) } },
            onSubmit = {
                viewModel.transfer()
                showTransferSheet = false
            },
            onClose = { showTransferSheet = false },
        )
    }

    // ── receipt, rebuilt by the server on every call ──────────────────────────
    state.receipt?.let { receipt ->
        ModalBottomSheet(onDismissRequest = viewModel::dismissReceipt) {
            SheetColumn {
                PurchaseReceiptDocument(
                    receipt = receipt,
                    downloaded = state.downloadedReceipts[receipt.purchaseId],
                    onDownload = { viewModel.downloadReceipt(receipt) },
                    onOpen = { item ->
                        if (!context.openSharedFile(item)) {
                            viewModel.reportReceiptActionError(UiText(R.string.market_err_no_app_opens, listOf(item.fileName)))
                        }
                    },
                    onShare = { item ->
                        if (!context.shareSharedFile(item)) {
                            viewModel.reportReceiptActionError(UiText(R.string.market_err_share_failed, listOf(item.fileName)))
                        }
                    },
                    onDismiss = viewModel::dismissReceipt,
                )
            }
        }
    }

    // The retirement certificate stays in the flow until dismissed, because it is the proof.
    state.retirement?.let { result ->
        ModalBottomSheet(onDismissRequest = viewModel::dismissRetirement) {
            SheetColumn {
                ContextHeader(
                    title = stringResource(R.string.market_title_retirement_certificate),
                    subtitle = stringResource(R.string.market_subtitle_retirement_certificate),
                    trailing = { TextButton(onClick = viewModel::dismissRetirement, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.market_close)) } },
                )
                RetirementCertificate(result)
                OutlinedButton(
                    onClick = viewModel::dismissRetirement,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text(stringResource(R.string.market_back_to_marketplace)) }
            }
        }
    }
}
