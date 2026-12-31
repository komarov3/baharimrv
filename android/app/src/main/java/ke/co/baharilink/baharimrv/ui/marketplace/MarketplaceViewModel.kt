package ke.co.baharilink.baharimrv.ui.marketplace

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.local.SessionMetadataStore
import ke.co.baharilink.baharimrv.data.local.UserRole
import ke.co.baharilink.baharimrv.data.local.capabilitiesFor
import ke.co.baharilink.baharimrv.data.local.userRole
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.data.remote.CreateForwardOrderRequest
import ke.co.baharilink.baharimrv.data.remote.ForwardOrderDto
import ke.co.baharilink.baharimrv.data.remote.HoldingDto
import ke.co.baharilink.baharimrv.data.remote.ListingDto
import ke.co.baharilink.baharimrv.data.remote.OrderDto
import ke.co.baharilink.baharimrv.data.remote.PaymentOrderStatusDto
import ke.co.baharilink.baharimrv.data.remote.PurchaseReceiptDto
import ke.co.baharilink.baharimrv.data.remote.PurchaseResultDto
import ke.co.baharilink.baharimrv.data.remote.ResaleListingDto
import ke.co.baharilink.baharimrv.data.remote.RetirementResultDto
import ke.co.baharilink.baharimrv.data.remote.StepUpRequest
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.domain.SharedDownload
import ke.co.baharilink.baharimrv.domain.saveSharedDownload
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.uiLiteral
import ke.co.baharilink.baharimrv.ui.credits.creditServerMessageText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A forward reservation is gated on its own step-up action, distinct from a purchase. The
 * repository mints tickets for the calls it exposes; this is the only buyer call it does not, so
 * the same three checks the repository makes are made here rather than assumed.
 */
private const val ACTION_FORWARD_RESERVATION = "forward_reservation"

/** A guard the app wrote itself, carrying the copy rather than English baked into an exception message. */
private class UiTextCopy(val text: UiText) : IllegalStateException()

private inline fun requireCopy(check: Boolean, text: UiText) {
    if (!check) throw UiTextCopy(text)
}

/** Server copy is shown as it arrived; the app's own guards are named by resource. */
private fun copyForDisplay(error: Throwable): UiText =
    (error as? UiTextCopy)?.text ?: creditServerMessageText(error)

data class MarketplaceUiState(
    val listings: LoadState<List<ListingDto>>? = null,
    val filters: MarketplaceFilters = MarketplaceFilters(),
    val filterErrors: Map<String, UiText> = emptyMap(),
    val applyingFilters: Boolean = false,
    val projectOptions: List<FilterOption> = emptyList(),
    val vintageOptions: List<String> = emptyList(),
    val productTypeOptions: List<String> = emptyList(),
    val reservableListings: List<ListingDto> = emptyList(),
    val holdings: List<HoldingDto> = emptyList(),
    val orders: List<OrderDto> = emptyList(),
    val forwardOrders: LoadState<List<ForwardOrderDto>>? = null,
    val resales: LoadState<List<ResaleListingDto>>? = null,
    val selectedListing: ListingDto? = null,
    val quantityTonnes: String = "",
    val password: String = "",
    val paymentMethod: String = "mpesa",
    val paymentPhone: String = "",
    val paymentStatus: PaymentOrderStatusDto? = null,
    /** The sentence this app wrote after the last payment check; a server reason stays in the DTO. */
    val paymentNotice: UiText? = null,
    val checkingPayment: Boolean = false,
    val purchase: PurchaseResultDto? = null,
    val retirement: RetirementResultDto? = null,
    val retirementBatchId: String = "",
    val retirementLabel: String = "",
    val retirementQuantity: String = "",
    val retirementReason: String = "",
    val retirementPassword: String = "",
    val transferBatchId: String = "",
    val transferLabel: String = "",
    val transferRecipientEmail: String = "",
    val transferQuantity: String = "",
    val transferPassword: String = "",
    val transferring: Boolean = false,
    val forwardListingId: String = "",
    val forwardQuantity: String = "",
    val forwardNotes: String = "",
    val forwardPassword: String = "",
    val forwardWorking: Boolean = false,
    val cancellingForwardId: String? = null,
    val receipt: PurchaseReceiptDto? = null,
    val receiptWorkingId: String? = null,
    val downloadedReceipts: Map<String, SharedDownload> = emptyMap(),
    val roleCode: String = "",
    val role: UserRole = UserRole.Unknown,
    val working: Boolean = false,
    val message: UiText? = null,
    val error: UiText? = null,

    /** Set when a portfolio call failed and what is on screen is the last value the server gave. */
    val staleSections: List<String> = emptyList(),
) {
    val canBuy: Boolean get() = capabilitiesFor(role).canBuy

    /**
     * Retirement is gated on custody, not on role: the server refuses a retirement only when this
     * account holds no tonnes of the batch. So the control follows the holdings the server
     * returned, and nothing else.
     */
    val canRetire: Boolean get() = holdings.isNotEmpty()
}

@HiltViewModel
class MarketplaceViewModel @Inject constructor(
    private val repository: ProjectRepository,
    private val api: BahariMrvApi,
    private val metadataStore: SessionMetadataStore,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(MarketplaceUiState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            metadataStore.session.collect { session ->
                _state.update { it.copy(roleCode = session.role, role = session.userRole) }
            }
        }
        load()
    }

    fun update(transform: (MarketplaceUiState) -> MarketplaceUiState) = _state.update(transform)

    fun load() {
        viewModelScope.launch {
            refreshInventory()
            refreshPortfolio()
            refreshResales()
        }
    }

    // ── inventory ─────────────────────────────────────────────────────────────

    /** Re-reads the server's inventory with the filter form exactly as it stands. */
    fun applyFilters() {
        val current = _state.value
        val errors = current.filters.validationErrors()
        if (errors.isNotEmpty()) {
            _state.update {
                it.copy(
                    filterErrors = errors,
                    error = UiText(R.string.market_err_filters_not_sent),
                )
            }
            return
        }
        _state.update { it.copy(filterErrors = emptyMap(), error = null) }
        viewModelScope.launch { refreshInventory() }
    }

    fun clearFilters() {
        _state.update {
            it.copy(filters = MarketplaceFilters(), filterErrors = emptyMap(), error = null)
        }
        viewModelScope.launch { refreshInventory() }
    }

    /**
     * Sets one filter and applies it at once for the values that are a single choice (project,
     * product type, vintage). Free text and prices go through [applyFilters] instead, so a
     * half-typed number never reaches the server.
     */
    fun setFilter(transform: (MarketplaceFilters) -> MarketplaceFilters) =
        _state.update { it.copy(filters = transform(it.filters), filterErrors = emptyMap()) }

    fun toggleProductType(productType: String) {
        _state.update { current ->
            val next = if (current.filters.productType == productType) "" else productType
            current.copy(filters = current.filters.copy(productType = next), filterErrors = emptyMap())
        }
        viewModelScope.launch { refreshInventory() }
    }

    fun toggleProject(projectId: String) {
        _state.update { current ->
            val next = if (current.filters.projectId == projectId) "" else projectId
            current.copy(filters = current.filters.copy(projectId = next), filterErrors = emptyMap())
        }
        viewModelScope.launch { refreshInventory() }
    }

    fun toggleVintage(vintage: String) {
        _state.update { current ->
            val next = if (current.filters.vintage == vintage) "" else vintage
            current.copy(filters = current.filters.copy(vintage = next), filterErrors = emptyMap())
        }
        viewModelScope.launch { refreshInventory() }
    }

    private suspend fun refreshInventory() {
        _state.update { it.copy(listings = LoadState.Loading, applyingFilters = true) }
        try {
            val listings = api.listings(_state.value.filters.toQueryMap()).listings
            _state.update { current ->
                current.copy(
                    listings = LoadState.Success(listings),
                    applyingFilters = false,
                    projectOptions = mergeProjectOptions(current.projectOptions, listings),
                    vintageOptions = mergeVintageOptions(current.vintageOptions, listings),
                    productTypeOptions = mergeProductTypeOptions(current.productTypeOptions, listings),
                    reservableListings = mergeReservable(current.reservableListings, listings),
                )
            }
        } catch (error: Exception) {
            _state.update {
                it.copy(listings = LoadState.Error(creditServerMessageText(error)), applyingFilters = false)
            }
        }
    }

    /** Forward listings this session has been offered, so a filter cannot empty the choice list. */
    private fun mergeReservable(existing: List<ListingDto>, incoming: List<ListingDto>): List<ListingDto> {
        val merged = existing.toMutableList()
        incoming.filter(::acceptsForwardReservation).forEach { listing ->
            if (merged.none { it.id == listing.id }) merged += listing
        }
        return merged
    }

    // ── custody, orders, secondary market ─────────────────────────────────────

    private suspend fun refreshPortfolio() {
        val current = _state.value
        val failed = mutableListOf<String>()
        val holdings = runCatching { repository.holdings() }.getOrElse {
            failed += "holdings"
            current.holdings
        }
        val orders = runCatching { repository.orders() }.getOrElse {
            failed += "orders"
            current.orders
        }
        _state.update {
            it.copy(
                holdings = holdings,
                orders = orders,
                staleSections = failed,
            )
        }
        refreshForwardOrders()
    }

    private suspend fun refreshForwardOrders() {
        _state.update { it.copy(forwardOrders = LoadState.Loading) }
        try {
            val orders = api.forwardOrders().orders
            _state.update { it.copy(forwardOrders = LoadState.Success(orders)) }
        } catch (error: Exception) {
            _state.update { it.copy(forwardOrders = LoadState.Error(creditServerMessageText(error))) }
        }
    }

    private suspend fun refreshResales() {
        _state.update { it.copy(resales = LoadState.Loading) }
        try {
            val resales = api.resaleListings().resales
            _state.update { it.copy(resales = LoadState.Success(resales)) }
        } catch (error: Exception) {
            _state.update { it.copy(resales = LoadState.Error(creditServerMessageText(error))) }
        }
    }

    // ── purchase ──────────────────────────────────────────────────────────────

    fun select(listing: ListingDto) = _state.update {
        it.copy(
            selectedListing = listing,
            purchase = null,
            paymentStatus = null,
            paymentNotice = null,
            paymentMethod = if (listing.pricePerTonne.currency.equals("KES", ignoreCase = true)) "mpesa" else "stripe",
            message = null,
            error = null,
        )
    }

    fun dismissPurchase() = _state.update { it.copy(purchase = null, paymentStatus = null, paymentNotice = null) }

    /** A purchase is a real money movement: the server's step-up ticket authorises it, not this device. */
    fun purchase() {
        val current = _state.value
        val listing = current.selectedListing
        if (listing == null) {
            _state.update { it.copy(error = UiText(R.string.market_err_select_listing)) }
            return
        }
        if (!current.canBuy) {
            _state.update { it.copy(error = UiText(R.string.market_err_role_cannot_buy_order)) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(working = true, error = null, message = null) }
            try {
                val method = current.paymentMethod.trim().lowercase().ifBlank { null }
                val result = repository.purchase(
                    password = current.password,
                    listingId = listing.id,
                    quantityTonnes = current.quantityTonnes,
                    paymentMethod = method,
                    phoneNumber = if (method == "mpesa") current.paymentPhone.ifBlank { null } else null,
                )
                _state.update { it.copy(working = false, purchase = result, paymentStatus = null, paymentNotice = null, password = "") }
                refreshPortfolio()
            } catch (error: Exception) {
                _state.update { it.copy(working = false, error = copyForDisplay(error)) }
            }
        }
    }

    /** Polls the server-side order status; credits are only treated as settled after a verified `paid` state. */
    fun checkPaymentStatus() {
        val orderId = _state.value.purchase?.paymentOrderId ?: return
        if (_state.value.checkingPayment) return
        viewModelScope.launch {
            _state.update { it.copy(checkingPayment = true, error = null) }
            try {
                val order = repository.paymentOrder(orderId)
                _state.update { current ->
                    val updatedPurchase = current.purchase?.let { p ->
                        when (order.status) {
                            "paid" -> p.copy(status = order.outcome.ifBlank { "confirmed" })
                            "failed", "expired" -> p.copy(status = "payment_failed")
                            else -> p
                        }
                    }
                    // The reason the API stated is its own wording; only the fallback this app invents is a resource.
                    val notice = when (order.status) {
                        "paid" -> order.providerReceipt?.takeIf { it.isNotBlank() }
                            ?.let { UiText(R.string.market_detail_payment_verified_receipt, listOf(it)) }
                            ?: UiText(R.string.market_detail_payment_verified)

                        "failed", "expired" -> order.failureReason?.takeIf { it.isNotBlank() }
                            ?.let { uiLiteral(it) }
                            ?: UiText(R.string.market_detail_payment_released, listOf(order.status))

                        else -> null
                    }
                    current.copy(
                        checkingPayment = false,
                        paymentStatus = order,
                        paymentNotice = notice ?: current.paymentNotice,
                        purchase = updatedPurchase,
                        message = if (order.status != "paid") current.message else if (order.outcome.isBlank()) {
                        UiText(R.string.market_msg_payment_verified_plain)
                    } else {
                        UiText(R.string.market_msg_payment_verified, listOf(order.outcome))
                    },
                    )
                }
                if (order.status == "paid") {
                    refreshInventory()
                    refreshPortfolio()
                }
            } catch (error: Exception) {
                _state.update { it.copy(checkingPayment = false, error = copyForDisplay(error)) }
            }
        }
    }

    // ── receipts ──────────────────────────────────────────────────────────────

    /** The receipt is rebuilt by the server on every call; nothing is composed on this device. */
    fun loadReceipt(purchaseId: String) {
        if (_state.value.receiptWorkingId != null) return
        viewModelScope.launch {
            _state.update { it.copy(receiptWorkingId = purchaseId, error = null, receipt = null) }
            try {
                val receipt = api.purchaseReceipt(purchaseId)
                _state.update { it.copy(receiptWorkingId = null, receipt = receipt) }
            } catch (error: Exception) {
                _state.update {
                    it.copy(receiptWorkingId = null, error = UiText(R.string.market_err_receipt_unavailable, listOf(creditServerMessageText(error))))
                }
            }
        }
    }

    fun downloadReceipt(receipt: PurchaseReceiptDto) {
        if (_state.value.receiptWorkingId != null) return
        viewModelScope.launch {
            _state.update { it.copy(receiptWorkingId = receipt.purchaseId, error = null) }
            try {
                val body = api.purchaseReceiptPdf(receipt.purchaseId, "pdf")
                val item = context.saveSharedDownload(
                    subfolder = "receipts",
                    suggestedName = "receipt-${receipt.purchaseId}.pdf",
                    mimeType = body.contentType()?.toString() ?: "application/pdf",
                    body = body,
                )
                _state.update {
                    it.copy(
                        receiptWorkingId = null,
                        downloadedReceipts = it.downloadedReceipts + (receipt.purchaseId to item),
                    )
                }
            } catch (error: Exception) {
                _state.update {
                    it.copy(receiptWorkingId = null, error = UiText(R.string.market_err_receipt_download_failed, listOf(creditServerMessageText(error))))
                }
            }
        }
    }

    fun dismissReceipt() = _state.update { it.copy(receipt = null) }

    fun reportReceiptActionError(message: UiText) = _state.update { it.copy(error = message) }

    // ── forward reservations ──────────────────────────────────────────────────

    fun openForwardSheet(listingId: String = _state.value.forwardListingId) = _state.update {
        it.copy(
            forwardListingId = listingId.ifBlank { it.reservableListings.firstOrNull()?.id.orEmpty() },
            error = null,
        )
    }

    fun selectForwardListing(listingId: String) = _state.update { it.copy(forwardListingId = listingId) }

    fun createForwardOrder() {
        val current = _state.value
        if (current.forwardWorking) return
        if (current.forwardListingId.isBlank()) {
            _state.update { it.copy(error = UiText(R.string.market_err_select_forward_listing)) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(forwardWorking = true, error = null, message = null) }
            try {
                val order = api.createForwardOrder(
                    CreateForwardOrderRequest(
                        listingId = current.forwardListingId,
                        quantityTonnes = current.forwardQuantity.trim(),
                        notes = current.forwardNotes.trim(),
                        stepUpCode = forwardReservationTicket(current.forwardPassword),
                        idempotencyKey = UUID.randomUUID().toString(),
                    ),
                )
                _state.update {
                    it.copy(
                        forwardWorking = false,
                        forwardPassword = "",
                        forwardQuantity = "",
                        forwardNotes = "",
                        message = UiText(
                            R.string.market_msg_reservation_recorded,
                            listOf(order.id, order.status, order.quantity, order.unitPrice, order.currency),
                        ),
                    )
                }
                refreshForwardOrders()
            } catch (error: Exception) {
                _state.update { it.copy(forwardWorking = false, error = copyForDisplay(error)) }
            }
        }
    }

    fun cancelForwardOrder(orderId: String) {
        if (_state.value.cancellingForwardId != null) return
        val order = _state.value.forwardOrders.successDataOrNull()?.firstOrNull { it.id == orderId }
        // The server answers any other status with 422, so the control is not offered and not sent.
        if (order == null || !forwardCancelEligible(order.status)) {
            _state.update { it.copy(error = UiText(R.string.market_err_cancel_not_reserved)) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(cancellingForwardId = orderId, error = null, message = null) }
            try {
                val updated = api.cancelForwardOrder(orderId)
                _state.update { it.copy(cancellingForwardId = null) }
                refreshForwardOrders()
                _state.update {
                    it.copy(message = UiText(R.string.market_msg_reservation_now, listOf(updated.id, updated.status)))
                }
            } catch (error: Exception) {
                _state.update {
                    it.copy(cancellingForwardId = null, error = UiText(R.string.market_err_cancellation_failed, listOf(creditServerMessageText(error))))
                }
            }
        }
    }

    /** Mirrors the repository's own ticket checks: a blank or mis-bound ticket is never sent. */
    private suspend fun forwardReservationTicket(password: String): String {
        requireCopy(password.isNotBlank(), UiText(R.string.market_err_confirm_password_reservation))
        val ticket = api.stepUp(StepUpRequest(password, ACTION_FORWARD_RESERVATION))
        requireCopy(ticket.stepUpCode.isNotBlank(), UiText(R.string.market_err_no_ticket))
        requireCopy(ticket.action == ACTION_FORWARD_RESERVATION, UiText(R.string.market_err_ticket_wrong_action))
        return ticket.stepUpCode
    }

    // ── retirement ────────────────────────────────────────────────────────────

    /** Prefills from the custody holding the buyer chose; the quantity is the server's string. */
    fun prefillRetirement(holding: HoldingDto) = _state.update {
        val prefill = retirePrefill(holding)
        it.copy(
            retirementBatchId = prefill.batchId,
            retirementQuantity = prefill.quantityTonnes,
            retirementLabel = prefill.label,
            error = null,
        )
    }

    /**
     * A holding supplies its own batch and tonnage, the same way a retirement does. The transfer then
     * goes through the identical server call the seller desk makes: custody authorises it, not a role.
     */
    fun prefillTransfer(holding: HoldingDto) = _state.update {
        val prefill = transferPrefill(holding)
        it.copy(
            transferBatchId = prefill.batchId,
            transferQuantity = prefill.quantityTonnes,
            transferLabel = prefill.label,
            error = null,
        )
    }

    fun transfer() {
        val current = _state.value
        viewModelScope.launch {
            _state.update { it.copy(transferring = true, error = null, message = null) }
            try {
                val res = repository.transferCredits(
                    password = current.transferPassword,
                    creditBatchId = current.transferBatchId,
                    recipientEmail = current.transferRecipientEmail,
                    quantityTonnes = current.transferQuantity,
                )
                _state.update {
                    it.copy(
                        transferring = false,
                        transferPassword = "",
                        transferRecipientEmail = "",
                        message = UiText(R.string.market_msg_transferred, listOf(res.quantityTonnes, res.recipientEmail)),
                    )
                }
                load()
            } catch (error: Exception) {
                _state.update { it.copy(transferring = false, error = copyForDisplay(error)) }
            }
        }
    }

    fun dismissRetirement() = _state.update { it.copy(retirement = null) }

    fun retire() {
        val current = _state.value
        if (current.working) return
        if (current.retirementBatchId.isBlank()) {
            _state.update { it.copy(error = UiText(R.string.market_err_choose_holding)) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(working = true, error = null, message = null) }
            try {
                val result = repository.retire(
                    password = current.retirementPassword,
                    creditBatchId = current.retirementBatchId,
                    quantityTonnes = current.retirementQuantity,
                    reason = current.retirementReason,
                )
                _state.update { it.copy(working = false, retirement = result, retirementPassword = "") }
                refreshPortfolio()
                refreshInventory()
            } catch (error: Exception) {
                _state.update { it.copy(working = false, error = copyForDisplay(error)) }
            }
        }
    }
}

private fun LoadState<List<ForwardOrderDto>>?.successDataOrNull(): List<ForwardOrderDto>? =
    (this as? LoadState.Success)?.data
