package ke.co.baharilink.baharimrv.ui.credits

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonParser
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.Year
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.local.SessionMetadataStore
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.data.remote.CreateCreditBatchRequest
import ke.co.baharilink.baharimrv.data.remote.CreateListingRequest
import ke.co.baharilink.baharimrv.data.remote.CreditBatchDto
import ke.co.baharilink.baharimrv.data.remote.HoldingDto
import ke.co.baharilink.baharimrv.data.remote.ListingDto
import ke.co.baharilink.baharimrv.data.remote.OrderDto
import ke.co.baharilink.baharimrv.data.remote.PaymentOrderStatusDto
import ke.co.baharilink.baharimrv.data.remote.ProjectRowDto
import ke.co.baharilink.baharimrv.data.remote.PurchaseResultDto
import ke.co.baharilink.baharimrv.data.remote.RetirementResultDto
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.domain.CreditBatchFormInput
import ke.co.baharilink.baharimrv.domain.MAX_CERTIFICATE_BYTES
import ke.co.baharilink.baharimrv.domain.SharedDownload
import ke.co.baharilink.baharimrv.domain.creditListingStatus
import ke.co.baharilink.baharimrv.domain.normalizeCurrencyCode
import ke.co.baharilink.baharimrv.domain.resolveCertificateMimeType
import ke.co.baharilink.baharimrv.domain.saveSharedDownload
import ke.co.baharilink.baharimrv.domain.shouldCreateBatch
import ke.co.baharilink.baharimrv.domain.validateCertificateUpload
import ke.co.baharilink.baharimrv.domain.validateCreditForm
import ke.co.baharilink.baharimrv.domain.validateCreditListingFields
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.readableMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException

data class CreditsUiState(
    val listings: LoadState<List<ListingDto>>? = null,
    val holdings: List<HoldingDto> = emptyList(),
    val orders: List<OrderDto> = emptyList(),
    val projects: List<ProjectRowDto> = emptyList(),
    val selectedListing: ListingDto? = null,
    val quantityTonnes: String = "",
    val password: String = "",
    val paymentMethod: String = "mpesa",
    val paymentPhone: String = "",
    val paymentStatus: PaymentOrderStatusDto? = null,
    val checkingPayment: Boolean = false,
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
    val listVintage: String = "",
    val listSerialStart: String = "",
    val listSerialEnd: String = "",
    val listQuantity: String = "",
    val listPrice: String = "",
    val listCurrency: String = "USD",
    val listProductType: String = "registry_issued",
    val createListingToo: Boolean = false,
    val listPublishImmediately: Boolean = false,
    val listFormErrors: Map<String, String> = emptyMap(),
    val pendingCreatedBatchId: String? = null,
    val pendingCreatedBatchLabel: String? = null,
    val partialNotice: String? = null,
    val batches: List<CreditBatchDto> = emptyList(),
    val batchesProjectId: String = "",
    val batchesLoading: Boolean = false,
    val batchesError: String? = null,
    val certificateWorkingId: String? = null,
    val downloadedCertificates: Map<String, SharedDownload> = emptyMap(),
    val userRole: String = "",
    val isAdmin: Boolean = false,
    val isProjectManager: Boolean = false,
    val working: Boolean = false,
    val purchase: PurchaseResultDto? = null,
    val retirement: RetirementResultDto? = null,
    val message: String? = null,
    val error: String? = null,
) {
    val canManageBatches: Boolean get() = isAdmin || isProjectManager
}

@HiltViewModel
class CreditsViewModel @Inject constructor(
    private val repository: ProjectRepository,
    private val api: BahariMrvApi,
    private val metadataStore: SessionMetadataStore,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(CreditsUiState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            metadataStore.session.collect { session ->
                val role = session.role
                _state.update {
                    it.copy(
                        userRole = role,
                        isAdmin = role.equals("platform_administrator", ignoreCase = true) || role.equals("admin", ignoreCase = true),
                        isProjectManager = role.equals("project_manager", ignoreCase = true),
                    )
                }
            }
        }
        load()
    }

    fun update(transform: (CreditsUiState) -> CreditsUiState) = _state.update(transform)

    fun select(listing: ListingDto) = _state.update {
        it.copy(
            selectedListing = listing,
            purchase = null,
            paymentStatus = null,
            paymentMethod = if (listing.pricePerTonne.currency.equals("KES", ignoreCase = true)) "mpesa" else "stripe",
            message = null,
            error = null,
        )
    }

    fun load() {
        viewModelScope.launch {
            refreshMarketplaceData()
            refreshBatches()
        }
    }

    private suspend fun refreshMarketplaceData() {
        _state.update { it.copy(listings = LoadState.Loading) }
        val current = _state.value
        try {
            val listings = repository.listings().listings
            val holdings = runCatching { repository.holdings() }.getOrDefault(current.holdings)
            val orders = runCatching { repository.orders() }.getOrDefault(current.orders)
            val projects = runCatching { repository.projects().rows }.getOrDefault(current.projects)
            _state.update {
                val resolvedProject = it.listProjectId.ifBlank { projects.firstOrNull()?.id.orEmpty() }
                it.copy(
                    listings = LoadState.Success(listings),
                    holdings = holdings,
                    orders = orders,
                    projects = projects,
                    listProjectId = resolvedProject,
                    batchesProjectId = it.batchesProjectId.ifBlank { resolvedProject },
                )
            }
        } catch (error: Exception) {
            val projects = runCatching { repository.projects().rows }.getOrDefault(current.projects)
            _state.update {
                val resolvedProject = it.listProjectId.ifBlank { projects.firstOrNull()?.id.orEmpty() }
                it.copy(
                    listings = LoadState.Error(creditServerMessage(error)),
                    projects = projects,
                    listProjectId = resolvedProject,
                    batchesProjectId = it.batchesProjectId.ifBlank { resolvedProject },
                )
            }
        }
    }

    private suspend fun refreshListingsOnly() {
        try {
            val listings = repository.listings().listings
            _state.update { it.copy(listings = LoadState.Success(listings)) }
        } catch (_: Exception) {
            // Keep prior listings visible; batch/list operation result is reported separately.
        }
    }

    fun selectBatchProject(projectId: String) {
        _state.update { it.copy(batchesProjectId = projectId, batchesError = null) }
        viewModelScope.launch { refreshBatches(projectId) }
    }

    private suspend fun refreshBatches(projectId: String? = null) {
        val target = projectId ?: _state.value.batchesProjectId.ifBlank { _state.value.listProjectId }
        if (target.isBlank()) {
            _state.update { it.copy(batches = emptyList(), batchesLoading = false, batchesError = null) }
            return
        }
        _state.update { it.copy(batchesProjectId = target, batchesLoading = true, batchesError = null) }
        try {
            val batches = repository.projectCreditBatches(target)
            _state.update { current ->
                if (current.batchesProjectId == target) {
                    current.copy(batches = batches, batchesLoading = false, batchesError = null)
                } else current
            }
        } catch (error: Exception) {
            _state.update { current ->
                if (current.batchesProjectId == target) {
                    current.copy(batchesLoading = false, batchesError = creditServerMessage(error))
                } else current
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
                _state.update { it.copy(working = false, error = creditServerMessage(error)) }
            }
        }
    }

    fun registerBatchAndList() {
        val current = _state.value
        if (current.working) return

        val pendingBatchId = current.pendingCreatedBatchId?.trim()?.takeIf { it.isNotEmpty() }
        val retryListingOnly = pendingBatchId != null
        val input = CreditBatchFormInput(
            projectId = current.listProjectId.trim(),
            registryName = current.listRegistryName,
            registryIssuanceId = current.listIssuanceId,
            vintage = current.listVintage,
            serialStart = current.listSerialStart,
            serialEnd = current.listSerialEnd,
            quantityTonnes = current.listQuantity,
            createListing = current.createListingToo,
            productType = current.listProductType,
            pricePerTonne = current.listPrice,
            currency = current.listCurrency,
            listingStatus = creditListingStatus(current.listPublishImmediately),
        )
        val projectId = current.listProjectId.trim()
        val validationErrors = if (retryListingOnly) {
            if (!current.createListingToo) {
                mapOf("createListingToo" to "Enable marketplace listing to retry the pending listing, or dismiss it.")
            } else {
                validateCreditListingFields(input)
            }
        } else {
            validateCreditForm(
                input,
                currentYear = Year.now().value,
                existingIssuanceIds = current.batches
                    .filter { it.projectId == projectId }
                    .map { it.registryIssuanceId },
            )
        }
        if (validationErrors.isNotEmpty()) {
            _state.update {
                it.copy(listFormErrors = validationErrors, error = "Check the highlighted credit form fields before submitting.")
            }
            return
        }

        viewModelScope.launch {
            _state.update {
                it.copy(working = true, error = null, message = null, partialNotice = null, listFormErrors = emptyMap())
            }

            var createdBatch: CreditBatchDto? = null
            val batchId: String
            val batchLabel: String

            if (shouldCreateBatch(pendingBatchId)) {
                try {
                    createdBatch = repository.createCreditBatch(
                        projectId,
                        CreateCreditBatchRequest(
                            registryName = input.registryName.trim(),
                            registryIssuanceId = input.registryIssuanceId.trim(),
                            vintage = input.vintage.trim().toInt(),
                            serialStart = input.serialStart.trim(),
                            serialEnd = input.serialEnd.trim(),
                            quantityTonnes = input.quantityTonnes.trim(),
                        ),
                    )
                } catch (batchError: Exception) {
                    _state.update {
                        it.copy(working = false, error = "Batch was not created: ${creditServerMessage(batchError)}")
                    }
                    refreshBatches(projectId)
                    return@launch
                }

                val created = createdBatch
                batchId = created.id
                batchLabel = created.registryIssuanceId
                _state.update {
                    it.copy(
                        pendingCreatedBatchId = if (current.createListingToo) created.id else null,
                        pendingCreatedBatchLabel = if (current.createListingToo) batchLabel else null,
                    )
                }
                // Surface the saved batch immediately, even if listing creation fails next.
                refreshBatches(projectId)
            } else {
                batchId = pendingBatchId!!
                batchLabel = current.pendingCreatedBatchLabel ?: input.registryIssuanceId.trim()
            }

            val listingStatus = creditListingStatus(current.listPublishImmediately)
            val currency = normalizeCurrencyCode(input.currency)
            if (current.createListingToo) {
                try {
                    repository.createListing(
                        CreateListingRequest(
                            batchId = batchId,
                            productType = input.productType.trim(),
                            pricePerTonne = input.pricePerTonne.trim(),
                            currency = currency,
                            status = listingStatus,
                        ),
                    )
                } catch (listingError: Exception) {
                    val reason = creditServerMessage(listingError)
                    val notice = "Batch $batchLabel was created (ID $batchId), but listing failed: $reason. " +
                        "Your batch is saved — use Retry listing to create only the listing, or attach a certificate below."
                    _state.update {
                        it.copy(
                            working = false,
                            pendingCreatedBatchId = batchId,
                            pendingCreatedBatchLabel = batchLabel,
                            partialNotice = notice,
                            message = null,
                            error = null,
                            batchesProjectId = projectId,
                        )
                    }
                    refreshBatches(projectId)
                    return@launch
                }
            }

            val summary = if (current.createListingToo) {
                val statusLabel = if (listingStatus == "active") {
                    "active listing (published immediately)"
                } else {
                    "draft listing (not publicly active)"
                }
                if (retryListingOnly) {
                    "Listing created for batch $batchLabel: $statusLabel, ${input.productType.trim()}, ${input.pricePerTonne.trim()} $currency per tonne."
                } else {
                    "Batch ${createdBatch?.registryIssuanceId ?: batchLabel} registered and $statusLabel created " +
                        "(${input.productType.trim()}, ${input.pricePerTonne.trim()} $currency per tonne)."
                }
            } else {
                "Batch ${createdBatch?.registryIssuanceId ?: batchLabel} registered (${createdBatch?.status.orEmpty()}). No marketplace listing was created."
            }

            _state.update {
                it.copy(
                    working = false,
                    pendingCreatedBatchId = null,
                    pendingCreatedBatchLabel = null,
                    partialNotice = null,
                    listRegistryName = "",
                    listIssuanceId = "",
                    listVintage = "",
                    listSerialStart = "",
                    listSerialEnd = "",
                    listQuantity = "",
                    listPrice = "",
                    listCurrency = "USD",
                    listProductType = "registry_issued",
                    createListingToo = false,
                    listPublishImmediately = false,
                    listProjectId = projectId,
                    batchesProjectId = projectId,
                    message = summary,
                    error = null,
                )
            }
            refreshListingsOnly()
            refreshBatches(projectId)
        }
    }

    fun retryPendingListing() = registerBatchAndList()

    fun dismissPendingListing() {
        val label = _state.value.pendingCreatedBatchLabel
        _state.update {
            it.copy(
                pendingCreatedBatchId = null,
                pendingCreatedBatchLabel = null,
                partialNotice = null,
                message = if (!label.isNullOrBlank()) {
                    "Pending listing dismissed. Batch $label remains registered on the server."
                } else {
                    it.message
                },
            )
        }
    }

    fun uploadBatchCertificate(batch: CreditBatchDto, uri: Uri) {
        if (_state.value.certificateWorkingId != null) return
        viewModelScope.launch {
            _state.update { it.copy(certificateWorkingId = batch.id, error = null, message = null) }
            try {
                val picked = withContext(Dispatchers.IO) { readCertificateForUpload(context, uri) }
                val localHash = sha256Hex(picked.bytes)
                val part = MultipartBody.Part.createFormData(
                    "file",
                    picked.fileName,
                    picked.bytes.toRequestBody(picked.mimeType.toMediaType()),
                )
                val updated = api.uploadBatchCertificate(batch.id, part)
                _state.update { current ->
                    current.copy(
                        batches = current.batches.map { if (it.id == batch.id) updated else it },
                        message = "Certificate uploaded: ${updated.certificateName ?: picked.fileName}. " +
                            "SHA-256 ${(updated.certificateSha256 ?: localHash).take(16)}…",
                    )
                }
                refreshBatches(batch.projectId)
            } catch (error: Exception) {
                _state.update { it.copy(error = "Certificate upload failed: ${creditServerMessage(error)}") }
            } finally {
                _state.update { it.copy(certificateWorkingId = null) }
            }
        }
    }

    fun downloadBatchCertificate(batch: CreditBatchDto) {
        if (_state.value.certificateWorkingId != null) return
        viewModelScope.launch {
            _state.update { it.copy(certificateWorkingId = batch.id, error = null, message = null) }
            try {
                val body = api.downloadBatchCertificate(batch.id)
                val mime = body.contentType()?.toString() ?: batch.certificateMime
                val item = context.saveSharedDownload(
                    subfolder = "certificates",
                    suggestedName = batch.certificateName ?: "${batch.registryIssuanceId}-certificate.pdf",
                    mimeType = mime,
                    body = body,
                )
                _state.update {
                    it.copy(
                        downloadedCertificates = it.downloadedCertificates + (batch.id to item),
                        message = item.description,
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(error = "Certificate download failed: ${creditServerMessage(error)}") }
            } finally {
                _state.update { it.copy(certificateWorkingId = null) }
            }
        }
    }

    fun reportCertificateActionError(message: String) {
        _state.update { it.copy(error = message) }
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
                val method = current.paymentMethod.trim().lowercase().ifBlank { null }
                val result = repository.purchase(
                    password = current.password,
                    listingId = listing.id,
                    quantityTonnes = current.quantityTonnes,
                    paymentMethod = method,
                    phoneNumber = if (method == "mpesa") current.paymentPhone.ifBlank { null } else null,
                )
                _state.update { it.copy(working = false, purchase = result, paymentStatus = null, password = "") }
                load()
            } catch (error: Exception) {
                _state.update { it.copy(working = false, error = creditServerMessage(error)) }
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
                            "paid" -> p.copy(
                                status = order.outcome.ifBlank { "confirmed" },
                                detail = "Payment verified${order.providerReceipt?.let { r -> " · receipt $r" } ?: ""}",
                            )
                            "failed", "expired" -> p.copy(
                                status = "payment_failed",
                                detail = order.failureReason ?: "Payment ${order.status}. Reserved credits were released.",
                            )
                            else -> p
                        }
                    }
                    current.copy(
                        checkingPayment = false,
                        paymentStatus = order,
                        purchase = updatedPurchase,
                        message = if (order.status == "paid") "Payment verified · ${order.outcome.ifBlank { "confirmed" }}" else current.message,
                    )
                }
                if (order.status == "paid") load()
            } catch (error: Exception) {
                _state.update { it.copy(checkingPayment = false, error = creditServerMessage(error)) }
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
                _state.update { it.copy(working = false, error = creditServerMessage(error)) }
            }
        }
    }
}

private data class PickedCertificate(
    val bytes: ByteArray,
    val fileName: String,
    val mimeType: String,
)

private fun readCertificateForUpload(context: Context, uri: Uri): PickedCertificate {
    var displayName: String? = null
    var declaredSize: Long? = null
    runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) displayName = cursor.getString(nameIndex)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) declaredSize = cursor.getLong(sizeIndex)
            }
        }
    }

    val rawName = displayName?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf { it.isNotBlank() }
        ?: "certificate.pdf"
    val providerMime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
    val mimeType = resolveCertificateMimeType(providerMime, rawName)
        ?: throw IllegalArgumentException("Certificate must be a PDF, PNG, or JPEG file (got ${providerMime ?: "unknown type"}).")

    if (declaredSize != null && declaredSize!! > MAX_CERTIFICATE_BYTES) {
        throw IllegalArgumentException("Certificate exceeds the 25 MB limit.")
    }

    val output = ByteArrayOutputStream()
    val input = context.contentResolver.openInputStream(uri)
        ?: throw IllegalArgumentException("Unable to open the selected certificate file.")
    input.use { stream ->
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            if (output.size().toLong() > MAX_CERTIFICATE_BYTES) {
                throw IllegalArgumentException("Certificate exceeds the 25 MB limit.")
            }
        }
    }
    val bytes = output.toByteArray()
    validateCertificateUpload(mimeType, rawName, bytes.size.toLong())?.let {
        throw IllegalArgumentException(it)
    }
    return PickedCertificate(bytes = bytes, fileName = rawName, mimeType = mimeType)
}

private fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

private fun creditServerMessage(error: Throwable): String {
    if (error is HttpException) {
        val raw = runCatching { error.response()?.errorBody()?.string() }.getOrNull()
        var code: String? = null
        var message: String? = null
        if (!raw.isNullOrBlank()) {
            runCatching {
                val root = JsonParser.parseString(raw).asJsonObject
                val errorObject = root.get("error")?.takeIf { it.isJsonObject }?.asJsonObject
                code = (errorObject?.get("code") ?: root.get("code"))?.takeIf { it.isJsonPrimitive }?.asString
                message = (errorObject?.get("message") ?: root.get("message"))?.takeIf { it.isJsonPrimitive }?.asString
            }
        }
        if (!message.isNullOrBlank()) return if (!code.isNullOrBlank()) "$message ($code)" else message!!
        return "Server request failed (HTTP ${error.code()}). No success state has been assumed."
    }
    return error.readableMessage()
}
