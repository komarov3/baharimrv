package ke.co.baharilink.baharimrv.ui.credits

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.CreditBatchDto
import ke.co.baharilink.baharimrv.data.remote.ListingDto
import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_CURRENCY
import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_ISSUANCE_ID
import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_PRICE
import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_PRODUCT_TYPE
import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_QUANTITY
import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_REGISTRY_NAME
import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_SERIAL_END
import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_SERIAL_START
import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_VINTAGE
import ke.co.baharilink.baharimrv.domain.SharedDownload
import ke.co.baharilink.baharimrv.domain.creditListingStatus
import ke.co.baharilink.baharimrv.domain.openSharedFile
import ke.co.baharilink.baharimrv.domain.shareSharedFile
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.ContextHeader
import ke.co.baharilink.baharimrv.ui.components.Disclosure
import ke.co.baharilink.baharimrv.ui.components.EmptyState
import ke.co.baharilink.baharimrv.ui.components.ErrorState
import ke.co.baharilink.baharimrv.ui.components.GroupSheet
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.LoadingState
import ke.co.baharilink.baharimrv.ui.components.MicroLabel
import ke.co.baharilink.baharimrv.ui.components.SheetDefRow
import ke.co.baharilink.baharimrv.ui.components.StatusChip
import ke.co.baharilink.baharimrv.ui.components.StatusDot
import ke.co.baharilink.baharimrv.ui.components.chainNetworkLabel
import ke.co.baharilink.baharimrv.ui.components.formatPrice
import ke.co.baharilink.baharimrv.ui.components.groupThousands
import ke.co.baharilink.baharimrv.ui.components.sheetRow
import ke.co.baharilink.baharimrv.ui.components.stateTone
import ke.co.baharilink.baharimrv.ui.marketplace.ActionRow
import ke.co.baharilink.baharimrv.ui.marketplace.NoticeRow
import ke.co.baharilink.baharimrv.ui.marketplace.SheetColumn
import ke.co.baharilink.baharimrv.ui.marketplace.TabularFigures
import ke.co.baharilink.baharimrv.ui.marketplace.TransferCreditsSheet
import ke.co.baharilink.baharimrv.ui.marketplace.TransferForm
import ke.co.baharilink.baharimrv.ui.marketplace.splitPrice
import ke.co.baharilink.baharimrv.ui.resolve

/**
 * The seller desk: batches this account registers, the listings built on them, their certificates,
 * and a custody transfer. Buying, holdings, orders, forward reservations and retirement moved to
 * `ui/marketplace/MarketplaceScreen.kt`, which is where a carbon buyer is sent instead.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CreditsScreen(
    onOpenMarketplace: () -> Unit = {},
    viewModel: CreditsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showTransferSheet by rememberSaveable { mutableStateOf(false) }
    var showSellerSheet by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    var pendingUploadBatchId by rememberSaveable { mutableStateOf<String?>(null) }
    val certificatePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val batchId = pendingUploadBatchId
        pendingUploadBatchId = null
        val batch = state.batches.firstOrNull { it.id == batchId }
        if (uri != null && batch != null) viewModel.uploadBatchCertificate(batch, uri)
    }

    val messageNotice = state.message?.resolve()
    val errorNotice = state.error?.resolve()
    LazyColumn(contentPadding = PaddingValues(13.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            ContextHeader(
                title = stringResource(R.string.cred_title),
                subtitle = stringResource(R.string.cred_subtitle),
                trailing = {
                    IconButton(onClick = viewModel::load) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.cred_cd_reload))
                    }
                },
            )
        }

        // ── one notice region: tone carries recoverability, each with its own action ──
        val notices = buildList<Pair<String, ChipTone>> {
            messageNotice?.let { add(it to ChipTone.POSITIVE) }
            errorNotice?.let { add(it to ChipTone.ERROR) }
        }
        val pendingListing = state.pendingCreatedBatchId != null || state.partialNotice != null
        if (notices.isNotEmpty() || pendingListing) {
            item {
                GroupSheet {
                    notices.forEachIndexed { index, notice ->
                        NoticeRow(notice.first, notice.second, divider = index > 0)
                    }
                    if (pendingListing) {
                        Column(
                            modifier = Modifier.fillMaxWidth().sheetRow(divider = notices.isNotEmpty()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            NoticeRow(
                                state.partialNotice?.resolve()
                                    ?: stringResource(R.string.cred_notice_no_listing_yet),
                                ChipTone.WARNING,
                                divider = notices.isNotEmpty(),
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = viewModel::retryPendingListing,
                                    enabled = !state.working,
                                    modifier = Modifier.height(48.dp),
                                ) { Text(stringResource(R.string.cred_action_retry_listing)) }
                                TextButton(onClick = viewModel::dismissPendingListing, modifier = Modifier.height(48.dp)) {
                                    Text(stringResource(R.string.cred_action_dismiss))
                                }
                            }
                        }
                    }
                }
            }
        }

        // The server refuses batch and listing writes for a role without them, so the desk says so
        // instead of presenting a form that can only fail.
        if (!state.canManageBatches) {
            item {
                GroupSheet {
                    NoticeRow(
                        stringResource(R.string.cred_notice_role_blocked),
                        ChipTone.WARNING,
                        divider = false,
                    )
                }
            }
        }

        item { MicroLabel(stringResource(R.string.cred_label_project_batches)) }
        if (state.projects.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.cred_empty_projects),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    state.projects.forEach { project ->
                        val selected = state.batchesProjectId == project.id
                        if (selected) {
                            Button(
                                onClick = { viewModel.selectBatchProject(project.id) },
                                modifier = Modifier.height(48.dp),
                            ) { Text(project.name) }
                        } else {
                            OutlinedButton(
                                onClick = { viewModel.selectBatchProject(project.id) },
                                modifier = Modifier.height(48.dp),
                            ) { Text(project.name) }
                        }
                    }
                }
            }
            state.batchesError?.let { batchError ->
                item {
                    GroupSheet { NoticeRow(batchError.resolve(), ChipTone.ERROR, divider = false) }
                }
            }
            if (state.batchesLoading && state.batches.isEmpty()) {
                item { LoadingState(stringResource(R.string.cred_loading_batches)) }
            } else if (state.batches.isEmpty()) {
                item {
                EmptyState(
                    stringResource(R.string.cred_empty_batches_title),
                    stringResource(R.string.cred_empty_batches_detail),
                )
            }
            } else {
                items(state.batches, key = { it.id }) { batch ->
                    BatchCertificateCard(
                        batch = batch,
                        canUpload = state.canManageBatches,
                        working = state.certificateWorkingId == batch.id,
                        downloaded = state.downloadedCertificates[batch.id],
                        onUpload = {
                            pendingUploadBatchId = batch.id
                            certificatePicker.launch("*/*")
                        },
                        onDownload = { viewModel.downloadBatchCertificate(batch) },
                        onTransfer = { viewModel.prefillTransfer(batch) },
                        onOpen = { item ->
                            if (!context.openSharedFile(item)) {
                                viewModel.reportCertificateActionError(UiText(R.string.cred_err_cannot_open, listOf(item.fileName)))
                            }
                        },
                        onShare = { item ->
                            if (!context.shareSharedFile(item)) {
                                viewModel.reportCertificateActionError(UiText(R.string.market_err_share_failed, listOf(item.fileName)))
                            }
                        },
                    )
                }
            }
        }

        // The seller's own listings, including the drafts a buyer never sees.
        item { MicroLabel(stringResource(R.string.cred_label_listings)) }
        when (val sellerListings = state.sellerListings) {
            LoadState.Loading -> item { LoadingState(stringResource(R.string.cred_loading_listings)) }
            is LoadState.Error -> item { ErrorState(sellerListings.text, viewModel::load) }
            is LoadState.Success -> {
                if (sellerListings.data.isEmpty()) {
                    item {
                        EmptyState(
                            stringResource(R.string.cred_empty_listings_title),
                            stringResource(R.string.cred_empty_listings_detail),
                        )
                    }
                } else {
                    item {
                        GroupSheet {
                            sellerListings.data.forEachIndexed { index, listing ->
                                SellerListingRow(listing, divider = index > 0)
                            }
                        }
                    }
                }
            }
            null -> item { LoadingState(stringResource(R.string.cred_loading_listings)) }
        }

        // ── one action group: each row states what its sheet does ─────────
        // Registration is role-gated by the server; the transfer below is not — it is gated on
        // custody, which only the server can see, so the row stays for every role on this desk.
        item {
            GroupSheet {
                if (state.canManageBatches) {
                    ActionRow(
                        label = stringResource(R.string.cred_action_register_label),
                        detail = stringResource(R.string.cred_detail_register),
                        divider = false,
                    ) { showSellerSheet = true }
                } else {
                    ActionRow(
                        label = stringResource(R.string.cred_action_register_label),
                        detail = stringResource(R.string.cred_detail_role_needed),
                        divider = false,
                    ) {
                        viewModel.update { current ->
                            current.copy(error = UiText(R.string.cred_err_role_refuses))
                        }
                    }
                }
                ActionRow(
                    label = stringResource(R.string.cred_action_transfer_label),
                    detail = stringResource(R.string.cred_action_transfer_detail),
                ) {
                    showTransferSheet = true
                }
                // Retirement lives on the Marketplace, and the server authorises it from custody rather
                // than from a role, so a seller who also holds tonnes needs a route to it from here.
                ActionRow(
                    label = stringResource(R.string.cred_action_marketplace_label),
                    detail = stringResource(R.string.cred_action_marketplace_detail),
                ) { onOpenMarketplace() }
            }
        }

        item {
            Disclosure(title = stringResource(R.string.cred_disclosure_title)) {
                Text(
                    stringResource(R.string.cred_disclosure_body_one),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.cred_disclosure_body_two),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
                working = state.working,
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

    if (showSellerSheet) {
        ModalBottomSheet(onDismissRequest = { showSellerSheet = false }) {
            SheetColumn {
                ContextHeader(
                    title = stringResource(R.string.cred_sheet_title),
                    subtitle = stringResource(R.string.cred_detail_register),
                    trailing = { TextButton(onClick = { showSellerSheet = false }, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.market_close)) } },
                )
                val retryListingOnly = state.pendingCreatedBatchId != null
                val batchFieldsLocked = retryListingOnly || state.working
                val formError: @Composable (String) -> String? = { key -> state.listFormErrors[key]?.resolve() }

                val batchSavedNotice = if (retryListingOnly) {
                    stringResource(
                        R.string.cred_notice_batch_saved,
                        state.pendingCreatedBatchLabel ?: "",
                        state.pendingCreatedBatchId.toString(),
                    )
                } else {
                    null
                }
                val sheetPartialNotice = state.partialNotice?.resolve()
                val sheetMessage = state.message?.resolve()
                val sheetError = state.error?.resolve()
                val sheetNotices = buildList<Pair<String, ChipTone>> {
                    batchSavedNotice?.let { add(it to ChipTone.WARNING) }
                    sheetPartialNotice?.let { add(it to ChipTone.WARNING) }
                    sheetMessage?.let { add(it to ChipTone.POSITIVE) }
                    sheetError?.let { add(it to ChipTone.ERROR) }
                }
                if (sheetNotices.isNotEmpty()) {
                    GroupSheet {
                        sheetNotices.forEachIndexed { index, notice ->
                            NoticeRow(notice.first, notice.second, divider = index > 0)
                        }
                    }
                }

                if (state.projects.isNotEmpty()) {
                    MicroLabel(stringResource(R.string.cred_label_select_project))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.projects.forEach { project ->
                            val isSelected = state.listProjectId == project.id
                            if (isSelected) {
                                Button(
                                    onClick = { viewModel.update { it.copy(listProjectId = project.id) } },
                                    enabled = !batchFieldsLocked,
                                    modifier = Modifier.height(48.dp),
                                ) { Text(project.name) }
                            } else {
                                OutlinedButton(
                                    onClick = { viewModel.update { it.copy(listProjectId = project.id) } },
                                    enabled = !batchFieldsLocked,
                                    modifier = Modifier.height(48.dp),
                                ) { Text(project.name) }
                            }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = state.listProjectId,
                        onValueChange = { v -> viewModel.update { it.copy(listProjectId = v) } },
                        label = { Text(stringResource(R.string.home_field_project_id)) },
                        enabled = !batchFieldsLocked,
                        singleLine = true,
                        isError = formError("projectId") != null,
                        supportingText = { formError("projectId")?.let { Text(it) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(value = state.listRegistryName, onValueChange = { v -> viewModel.update { it.copy(listRegistryName = v) } }, label = { Text(stringResource(R.string.cred_field_registry_name)) }, enabled = !batchFieldsLocked, singleLine = true, isError = formError(CREDIT_FIELD_REGISTRY_NAME) != null, supportingText = { formError(CREDIT_FIELD_REGISTRY_NAME)?.let { Text(it) } }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = state.listIssuanceId, onValueChange = { v -> viewModel.update { it.copy(listIssuanceId = v) } }, label = { Text(stringResource(R.string.cred_field_issuance_id)) }, enabled = !batchFieldsLocked, singleLine = true, isError = formError(CREDIT_FIELD_ISSUANCE_ID) != null, supportingText = { formError(CREDIT_FIELD_ISSUANCE_ID)?.let { Text(it) } }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = state.listVintage, onValueChange = { v -> viewModel.update { it.copy(listVintage = v) } }, label = { Text(stringResource(R.string.cred_field_vintage, java.time.Year.now().value + 1)) }, placeholder = { Text(stringResource(R.string.cred_placeholder_vintage)) }, enabled = !batchFieldsLocked, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = formError(CREDIT_FIELD_VINTAGE) != null, supportingText = { formError(CREDIT_FIELD_VINTAGE)?.let { Text(it) } }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = state.listSerialStart, onValueChange = { v -> viewModel.update { it.copy(listSerialStart = v) } }, label = { Text(stringResource(R.string.cred_field_serial_start)) }, enabled = !batchFieldsLocked, singleLine = true, isError = formError(CREDIT_FIELD_SERIAL_START) != null, supportingText = { formError(CREDIT_FIELD_SERIAL_START)?.let { Text(it) } }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = state.listSerialEnd, onValueChange = { v -> viewModel.update { it.copy(listSerialEnd = v) } }, label = { Text(stringResource(R.string.cred_field_serial_end)) }, enabled = !batchFieldsLocked, singleLine = true, isError = formError(CREDIT_FIELD_SERIAL_END) != null, supportingText = { formError(CREDIT_FIELD_SERIAL_END)?.let { Text(it) } }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = state.listQuantity, onValueChange = { v -> viewModel.update { it.copy(listQuantity = v) } }, label = { Text(stringResource(R.string.market_field_quantity_tco2e)) }, enabled = !batchFieldsLocked, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), isError = formError(CREDIT_FIELD_QUANTITY) != null, supportingText = { formError(CREDIT_FIELD_QUANTITY)?.let { Text(it) } }, modifier = Modifier.fillMaxWidth())

                SellerCheckboxRow(
                    label = stringResource(R.string.cred_opt_create_listing),
                    detail = stringResource(R.string.cred_opt_create_listing_detail),
                    checked = state.createListingToo,
                    enabled = !state.working,
                    onCheckedChange = { checked -> viewModel.update { it.copy(createListingToo = checked) } },
                )

                if (state.createListingToo) {
                    MicroLabel(stringResource(R.string.cred_label_product_type))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("registry_issued", "forward").forEach { option ->
                            if (state.listProductType == option) {
                                Button(onClick = { viewModel.update { it.copy(listProductType = option) } }, modifier = Modifier.height(48.dp)) { Text(option) }
                            } else {
                                OutlinedButton(onClick = { viewModel.update { it.copy(listProductType = option) } }, modifier = Modifier.height(48.dp)) { Text(option) }
                            }
                        }
                    }
                    formError(CREDIT_FIELD_PRODUCT_TYPE)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    OutlinedTextField(
                        value = state.listPrice,
                        onValueChange = { v -> viewModel.update { it.copy(listPrice = v) } },
                        label = { Text(stringResource(R.string.cred_field_price)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = formError(CREDIT_FIELD_PRICE) != null,
                        supportingText = { formError(CREDIT_FIELD_PRICE)?.let { Text(it) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = state.listCurrency,
                        onValueChange = { v -> viewModel.update { it.copy(listCurrency = v.uppercase()) } },
                        label = { Text(stringResource(R.string.cred_field_currency)) },
                        singleLine = true,
                        isError = formError(CREDIT_FIELD_CURRENCY) != null,
                        supportingText = {
                            val errorText = formError(CREDIT_FIELD_CURRENCY)
                            if (errorText != null) Text(errorText) else Text(stringResource(R.string.cred_hint_currency))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SellerCheckboxRow(
                        label = stringResource(R.string.cred_opt_publish),
                        detail = stringResource(
                            R.string.cred_opt_publish_detail,
                            creditListingStatus(state.listPublishImmediately),
                        ),
                        checked = state.listPublishImmediately,
                        enabled = !state.working,
                        onCheckedChange = { checked -> viewModel.update { it.copy(listPublishImmediately = checked) } },
                    )
                }

                Button(
                    onClick = viewModel::registerBatchAndList,
                    enabled = !state.working,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text(
                        when {
                            state.working -> stringResource(R.string.cred_btn_working)
                            retryListingOnly -> stringResource(R.string.cred_action_retry_listing)
                            state.createListingToo -> stringResource(R.string.cred_btn_register_and_list)
                            else -> stringResource(R.string.cred_btn_register_batch)
                        },
                    )
                }
                if (retryListingOnly) {
                    OutlinedButton(
                        onClick = viewModel::dismissPendingListing,
                        enabled = !state.working,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) { Text(stringResource(R.string.cred_btn_dismiss_pending)) }
                }
            }
        }
    }
}

/**
 * A listing as its project sees it: the server's own status word (a draft is never rendered like an
 * active offer), price, and what is still unsold. Read-only — publishing and edits happen through
 * the batch sheet, and the server decides both.
 */
@Composable
private fun SellerListingRow(listing: ListingDto, divider: Boolean) {
    val (priceValue, priceUnit) = splitPrice(formatPrice(listing.pricePerTonne), listing.pricePerTonne.currency)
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
                    listing.productType,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(
                        R.string.cred_listing_meta,
                        listing.vintage,
                        groupThousands(listing.availableTonnes),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                StatusChip(listing.status, tone = stateTone(listing.status))
                Text(
                    priceValue,
                    style = MaterialTheme.typography.titleMedium.merge(TabularFigures),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.End,
                )
                priceUnit?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusDot(listing.registry.status, tone = stateTone(listing.registry.status))
            Text(
                "${listing.registry.name} · ${chainNetworkLabel(listing.mode)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            stringResource(R.string.cred_listing_batch_ref, listing.batchId),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SellerCheckboxRow(
    label: String,
    detail: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatchCertificateCard(
    batch: CreditBatchDto,
    canUpload: Boolean,
    working: Boolean,
    downloaded: SharedDownload?,
    onUpload: () -> Unit,
    onDownload: () -> Unit,
    onTransfer: () -> Unit,
    onOpen: (SharedDownload) -> Unit,
    onShare: (SharedDownload) -> Unit,
) {
    // One disclosure per batch: the status the card used to print twice now appears once, with its tone.
    Disclosure(
        title = batch.registryIssuanceId,
        subtitle = if (batch.certificateName.isNullOrBlank()) {
            stringResource(R.string.cred_cert_none)
        } else {
            stringResource(R.string.cred_cert_named, batch.certificateName)
        },
    ) {
        GroupSheet {
            Row(
                modifier = Modifier.fillMaxWidth().sheetRow(divider = false),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    stringResource(R.string.plant_label_status),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                StatusDot(batch.status, tone = stateTone(batch.status))
            }
            SheetDefRow(
                stringResource(R.string.cred_row_registry_vintage),
                "${batch.registryName} · ${batch.vintage}",
            )
            SheetDefRow(
                stringResource(R.string.cred_row_available),
                stringResource(
                    R.string.cred_row_available_value,
                    groupThousands(batch.availableQuantity),
                    groupThousands(batch.quantity),
                ),
            )
            batch.certificateSha256?.let { sha ->
                SheetDefRow("SHA-256", sha, monospace = true)
            }
            if (working) {
                Row(
                    modifier = Modifier.fillMaxWidth().sheetRow(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.cred_cert_working), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!batch.certificateName.isNullOrBlank() || canUpload) {
                Column(
                    modifier = Modifier.fillMaxWidth().sheetRow(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!batch.certificateName.isNullOrBlank()) {
                            OutlinedButton(onClick = onDownload, enabled = !working, modifier = Modifier.height(48.dp)) {
                                Text(stringResource(R.string.cred_btn_download_certificate))
                            }
                        }
                        if (canUpload) {
                            Button(onClick = onUpload, enabled = !working, modifier = Modifier.height(48.dp)) {
                                Text(
                                    stringResource(
                                        if (batch.certificateName.isNullOrBlank()) {
                                            R.string.cred_btn_upload_certificate
                                        } else {
                                            R.string.cred_btn_replace_certificate
                                        },
                                    )
                                )
                            }
                        }
                    }
                }
            }
            // A batch reference is the one field the transfer sheet needs and was typed by hand for.
            Column(
                modifier = Modifier.fillMaxWidth().sheetRow(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = onTransfer, modifier = Modifier.height(48.dp)) {
                    Text(stringResource(R.string.cred_btn_fill_transfer))
                }
            }
            downloaded?.let { item ->
                Column(
                    modifier = Modifier.fillMaxWidth().sheetRow(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(item.descriptionText.resolve(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onOpen(item) }, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.market_action_open)) }
                        OutlinedButton(onClick = { onShare(item) }, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.market_action_share)) }
                    }
                }
            }
        }
    }
}
