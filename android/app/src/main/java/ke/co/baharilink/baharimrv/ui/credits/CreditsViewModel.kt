package ke.co.baharilink.baharimrv.ui.credits

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.remote.HoldingDto
import ke.co.baharilink.baharimrv.data.remote.ListingDto
import ke.co.baharilink.baharimrv.data.remote.OrderDto
import ke.co.baharilink.baharimrv.data.remote.ProjectRowDto
import ke.co.baharilink.baharimrv.data.remote.PurchaseResultDto
import ke.co.baharilink.baharimrv.data.remote.RetirementResultDto
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.readableMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CreditsUiState(
    val listings: LoadState<List<ListingDto>>? = null,
    val holdings: List<HoldingDto> = emptyList(),
    val orders: List<OrderDto> = emptyList(),
    val projects: List<ProjectRowDto> = emptyList(),
    val selectedListing: ListingDto? = null,
    val quantityTonnes: String = "",
    val password: String = "",
    val retirementBatchId: String = "",
    val retirementQuantity: String = "",
    val retirementReason: String = "",
    val retirementPassword: String = "",
    val transferBatchId: String = "",
    val transferRecipientEmail: String = "",
    val transferQuantity: String = "",
    val transferPassword: String = "",
    val listProjectId: String = "",
    val listRegistryName: String = "",
    val listIssuanceId: String = "",
    val listVintage: String = "2026",
    val listSerialStart: String = "",
    val listSerialEnd: String = "",
    val listQuantity: String = "",
    val listPrice: String = "",
    val listCurrency: String = "USD",
    val listProductType: String = "registry_issued",
    val working: Boolean = false,
    val purchase: PurchaseResultDto? = null,
    val retirement: RetirementResultDto? = null,
    val message: String? = null,
    val error: String? = null,
)

@HiltViewModel
class CreditsViewModel @Inject constructor(private val repository: ProjectRepository) : ViewModel() {
    private val _state = MutableStateFlow(CreditsUiState())
    val state = _state.asStateFlow()

    init {
        load()
    }

    fun update(transform: (CreditsUiState) -> CreditsUiState) = _state.update(transform)

    fun select(listing: ListingDto) = _state.update {
        it.copy(selectedListing = listing, purchase = null, message = null, error = null)
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(listings = LoadState.Loading) }
            try {
                val listings = repository.listings().listings
                val holdings = runCatching { repository.holdings() }.getOrDefault(emptyList())
                val orders = runCatching { repository.orders() }.getOrDefault(emptyList())
                val projects = runCatching { repository.projects().rows }.getOrDefault(emptyList())
                _state.update {
                    it.copy(
                        listings = LoadState.Success(listings),
                        holdings = holdings,
                        orders = orders,
                        projects = projects,
                        listProjectId = it.listProjectId.ifBlank { projects.firstOrNull()?.id.orEmpty() },
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(listings = LoadState.Error(error.readableMessage())) }
            }
        }
    }

    fun prefillRetirement(holding: HoldingDto) = _state.update {
        it.copy(
            retirementBatchId = holding.batchId,
            retirementQuantity = holding.ownedTonnes,
            transferBatchId = holding.batchId,
            transferQuantity = holding.ownedTonnes,
            error = null,
        )
    }

    fun transfer() {
        val current = _state.value
        viewModelScope.launch {
            _state.update { it.copy(working = true, error = null, message = null) }
            try {
                val res = repository.transferCredits(
                    password = current.transferPassword,
                    creditBatchId = current.transferBatchId,
                    recipientEmail = current.transferRecipientEmail,
                    quantityTonnes = current.transferQuantity,
                )
                _state.update {
                    it.copy(
                        working = false,
                        transferPassword = "",
                        transferRecipientEmail = "",
                        message = "Transferred ${res.quantityTonnes} tCO2e to ${res.recipientEmail}.",
                    )
                }
                load()
            } catch (error: Exception) {
                _state.update { it.copy(working = false, error = error.readableMessage()) }
            }
        }
    }

    fun registerBatchAndList() {
        val current = _state.value
        viewModelScope.launch {
            _state.update { it.copy(working = true, error = null, message = null) }
            try {
                val projectId = current.listProjectId.trim().ifBlank { error("Project ID is required.") }
                val batch = repository.createCreditBatch(
                    projectId,
                    ke.co.baharilink.baharimrv.data.remote.CreateCreditBatchRequest(
                        registryName = current.listRegistryName.trim(),
                        registryIssuanceId = current.listIssuanceId.trim(),
                        vintage = current.listVintage.toIntOrNull() ?: 2026,
                        serialStart = current.listSerialStart.trim(),
                        serialEnd = current.listSerialEnd.trim(),
                        quantityTonnes = current.listQuantity.trim(),
                    ),
                )
                if (current.listPrice.isNotBlank()) {
                    repository.createListing(
                        ke.co.baharilink.baharimrv.data.remote.CreateListingRequest(
                            batchId = batch.id,
                            productType = current.listProductType,
                            pricePerTonne = current.listPrice.trim(),
                            currency = current.listCurrency.trim().uppercase().ifBlank { "USD" },
                            status = "active",
                        ),
                    )
                }
                _state.update {
                    it.copy(
                        working = false,
                        listIssuanceId = "",
                        listSerialStart = "",
                        listSerialEnd = "",
                        listQuantity = "",
                        listPrice = "",
                        message = "Batch ${batch.registryIssuanceId} registered (${batch.status}).",
                    )
                }
                load()
            } catch (error: Exception) {
                _state.update { it.copy(working = false, error = error.readableMessage()) }
            }
        }
    }

    /** A purchase is a real money movement: the server's step-up ticket authorises it, not this device. */
    fun purchase() {
        val current = _state.value
        val listing = current.selectedListing
        if (listing == null) {
            _state.update { it.copy(error = "Select a listing first.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(working = true, error = null, message = null) }
            try {
                val result = repository.purchase(current.password, listing.id, current.quantityTonnes)
                _state.update { it.copy(working = false, purchase = result, password = "") }
                load()
            } catch (error: Exception) {
                _state.update { it.copy(working = false, error = error.readableMessage()) }
            }
        }
    }

    fun retire() {
        val current = _state.value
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
            } catch (error: Exception) {
                _state.update { it.copy(working = false, error = error.readableMessage()) }
            }
        }
    }
}
