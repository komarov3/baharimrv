package ke.co.baharilink.baharimrv.ui.wallet

import android.content.Context
import ke.co.baharilink.baharimrv.ui.components.readableMessageText
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.ProjectSelectionStore
import ke.co.baharilink.baharimrv.data.remote.DocumentDto
import ke.co.baharilink.baharimrv.data.remote.ProjectPayoutsDto
import ke.co.baharilink.baharimrv.data.remote.ReconciliationDto
import ke.co.baharilink.baharimrv.data.remote.WalletDto
import ke.co.baharilink.baharimrv.data.remote.WithdrawalDto
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.domain.saveDownload
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.uiLiteral
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException

data class WalletUiState(
    val projectId: String = "",
    val wallet: LoadState<WalletDto>? = null,
    val reconciliation: LoadState<ReconciliationDto>? = null,
    val documents: LoadState<List<DocumentDto>>? = null,
    val payouts: ProjectPayoutsDto? = null,
    val withdrawals: List<WithdrawalDto> = emptyList(),
    val mpesaPhone: String = "",
    val withdrawAmount: String = "",
    val withdrawRail: String = "mpesa",
    val withdrawPhone: String = "",
    val withdrawPassword: String = "",
    val payoutWorking: Boolean = false,
    val working: Boolean = false,
    val message: UiText? = null,
    val error: UiText? = null,
)

/** Every figure here is the server's own; this screen never derives a balance locally. */
@HiltViewModel
class WalletViewModel @Inject constructor(
    private val repository: ProjectRepository,
    private val selection: ProjectSelectionStore,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(WalletUiState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            selection.selectedProjectId.collect { id ->
                if (_state.value.projectId.isBlank() && id.isNotBlank()) {
                    _state.update { it.copy(projectId = id) }
                    load(id)
                }
            }
        }
    }

    fun update(transform: (WalletUiState) -> WalletUiState) = _state.update(transform)

    fun updateProjectId(value: String) = _state.update { it.copy(projectId = value) }

    fun load() {
        val id = _state.value.projectId.trim()
        if (id.isBlank()) {
            _state.update { it.copy(wallet = LoadState.Error(UiText(R.string.wallet_err_project_id_required))) }
            return
        }
        load(id)
    }

    private fun load(projectId: String) {
        viewModelScope.launch {
            _state.update {
                it.copy(
                    wallet = LoadState.Loading, reconciliation = LoadState.Loading, documents = LoadState.Loading,
                    payouts = null, withdrawals = emptyList(), error = null,
                )
            }
            selection.select(projectId)
            loadInto({ repository.wallet(projectId) }) { wallet -> _state.update { it.copy(wallet = wallet) } }
            loadInto({ repository.reconciliation(projectId) }) { reconciliation ->
                _state.update { it.copy(reconciliation = reconciliation) }
            }
            loadInto({ repository.documents(projectId).documents }) { documents ->
                _state.update { it.copy(documents = documents) }
            }
            loadPayoutsInto(projectId)
        }
    }

    private suspend fun loadPayoutsInto(projectId: String) {
        try {
            val payouts = repository.projectPayouts(projectId)
            val withdrawals = try { repository.projectWithdrawals(projectId) } catch (_: Exception) { emptyList() }
            _state.update {
                it.copy(
                    payouts = payouts,
                    withdrawals = withdrawals,
                    mpesaPhone = payouts.account.mpesaPhone.orEmpty(),
                    withdrawRail = if (it.withdrawRail == "stripe" && payouts.balances.any { b -> b.currency != "KES" }) "stripe" else defaultRail(payouts),
                    withdrawPhone = it.withdrawPhone.ifBlank { payouts.account.mpesaPhone.orEmpty() },
                )
            }
        } catch (error: Exception) {
            if (error is HttpException && error.code() == 403) {
                // Non-manager viewers get the wallet import view without payout controls.
                _state.update { it.copy(payouts = null, withdrawals = emptyList()) }
            }
        }
    }

    private fun defaultRail(payouts: ProjectPayoutsDto): String {
        val kesAvailable = payouts.balances.firstOrNull { it.currency == "KES" } != null
        return if (kesAvailable) "mpesa" else "stripe"
    }

    fun saveMpesaPhone() {
        val projectId = _state.value.projectId.trim()
        viewModelScope.launch {
            _state.update { it.copy(payoutWorking = true, error = null, message = null) }
            try {
                val account = repository.updatePayoutAccount(_state.value.mpesaPhone)
                _state.update {
                    it.copy(
                        payoutWorking = false,
                        payouts = it.payouts?.copy(account = account),
                        mpesaPhone = account.mpesaPhone.orEmpty(),
                        message = UiText(R.string.wallet_msg_phone_saved),
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(payoutWorking = false, error = error.readableMessageText()) }
            }
        }
    }

    fun startStripeOnboarding(country: String, onOpenUrl: (String) -> Unit) {
        val projectId = _state.value.projectId.trim()
        viewModelScope.launch {
            _state.update { it.copy(payoutWorking = true, error = null, message = null) }
            try {
                val result = repository.startStripeOnboarding(country.trim().ifBlank { null })
                _state.update { it.copy(payoutWorking = false, payouts = it.payouts?.copy(account = result.account)) }
                onOpenUrl(result.url)
            } catch (error: Exception) {
                _state.update { it.copy(payoutWorking = false, error = error.readableMessageText()) }
            }
        }
    }

    fun requestWithdrawal() {
        val current = _state.value
        val projectId = current.projectId.trim()
        if (current.withdrawAmount.isBlank()) {
            _state.update { it.copy(error = UiText(R.string.wallet_err_amount_required)) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(payoutWorking = true, error = null, message = null) }
            try {
                val w = repository.requestWithdrawal(
                    password = current.withdrawPassword,
                    projectId = projectId,
                    amount = current.withdrawAmount,
                    currency = if (current.withdrawRail == "mpesa") "KES" else (selectedNonKesCurrency() ?: "USD"),
                    rail = current.withdrawRail,
                    phoneNumber = current.withdrawPhone,
                )
                loadPayoutsInto(projectId)
                _state.update {
                    val message = when (w.status) {
                        "paid" -> UiText(R.string.wallet_msg_paid, listOf(w.providerReceipt ?: w.providerReference ?: w.id))
                        "processing", "pending" -> UiText(R.string.wallet_msg_submitted, listOf(w.status))
                        "failed" -> null
                        else -> UiText(R.string.wallet_msg_status, listOf(w.status))
                    }
                    it.copy(
                        payoutWorking = false,
                        withdrawPassword = "",
                        withdrawAmount = if (w.status == "failed") it.withdrawAmount else "",
                        message = message,
                        error = if (w.status == "failed")
                            (w.failureReason?.let { uiLiteral(it) } ?: UiText(R.string.wallet_msg_failed))
                        else null,
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(payoutWorking = false, error = error.readableMessageText()) }
            }
        }
    }

    private fun selectedNonKesCurrency(): String? =
        _state.value.payouts?.balances?.firstOrNull { it.currency != "KES" }?.currency

    fun download(document: DocumentDto) {
        viewModelScope.launch {
            _state.update { it.copy(working = true, error = null, message = null) }
            try {
                val body = repository.downloadDocument(document.id)
                _state.update {
                    it.copy(working = false, message = appContext.saveDownload("documents", document.name, body))
                }
            } catch (error: Exception) {
                _state.update { it.copy(working = false, error = error.readableMessageText()) }
            }
        }
    }

    private suspend fun <T> loadInto(call: suspend () -> T, sink: (LoadState<T>) -> Unit) {
        try {
            sink(LoadState.Success(call()))
        } catch (error: Exception) {
            sink(LoadState.Error(error.readableMessageText()))
        }
    }
}
