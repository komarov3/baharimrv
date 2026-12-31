package ke.co.baharilink.baharimrv.ui.credits

import ke.co.baharilink.baharimrv.ui.components.CopyFailure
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
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.SessionMetadataStore
import ke.co.baharilink.baharimrv.data.local.UserRole
import ke.co.baharilink.baharimrv.data.local.capabilitiesFor
import ke.co.baharilink.baharimrv.data.local.userRole
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.data.remote.CreateCreditBatchRequest
import ke.co.baharilink.baharimrv.data.remote.CreateListingRequest
import ke.co.baharilink.baharimrv.data.remote.CreditBatchDto
import ke.co.baharilink.baharimrv.data.remote.ListingDto
import ke.co.baharilink.baharimrv.data.remote.ProjectRowDto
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
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.uiLiteral
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.readableMessageText
import ke.co.baharilink.baharimrv.util.LocalePreferences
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
    val projects: List<ProjectRowDto> = emptyList(),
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
    val listFormErrors: Map<String, UiText> = emptyMap(),
    val pendingCreatedBatchId: String? = null,
    val pendingCreatedBatchLabel: String? = null,
    val partialNotice: UiText? = null,
    val batches: List<CreditBatchDto> = emptyList(),
    val batchesProjectId: String = "",
    val batchesLoading: Boolean = false,
    val batchesError: UiText? = null,
    val certificateWorkingId: String? = null,
    val downloadedCertificates: Map<String, SharedDownload> = emptyMap(),

    /** The project's own listings, as the seller sees them. A buyer reads the Marketplace instead. */
    val sellerListings: LoadState<List<ListingDto>>? = null,
    val transferBatchId: String = "",
    val transferRecipientEmail: String = "",
    val transferQuantity: String = "",
    val transferPassword: String = "",
    val roleCode: String = "",
    val role: UserRole = UserRole.Unknown,
    val working: Boolean = false,
    // Named copy, not prose: the surface resolves these, so a language switch re-renders them.
    val message: UiText? = null,
    val error: UiText? = null,
) {
    val canManageBatches: Boolean get() = capabilitiesFor(role).canManageBatches

    /**
     * Mirrors the server's own buying gate so this surface can point a buyer at the Marketplace
     * rather than offer an order the marketplace endpoints refuse. The buyer flows themselves now
     * live in `ui/marketplace`, not here.
     */
    val canBuy: Boolean get() = capabilitiesFor(role).canBuy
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
                _state.update { it.copy(roleCode = session.role, role = session.userRole) }
            }
        }
        load()
    }

    fun update(transform: (CreditsUiState) -> CreditsUiState) = _state.update(transform)

    fun load() {
        viewModelScope.launch {
            refreshProjects()
            refreshBatches()
        }
    }

    /**
     * Only the projects the seller can register batches against. A buyer is refused here, which is
     * exactly why the buyer surface reads inventory from `/marketplace/listings` instead.
     */
    private suspend fun refreshProjects() {
        val current = _state.value
        val projects = runCatching { repository.projects().rows }
            .getOrDefault(current.projects)
        _state.update {
            val resolvedProject = it.listProjectId.ifBlank { projects.firstOrNull()?.id.orEmpty() }
            it.copy(
                projects = projects,
                listProjectId = resolvedProject,
                batchesProjectId = it.batchesProjectId.ifBlank { resolvedProject },
            )
        }
        refreshSellerListings()
    }

    /** The selected project's own listings, in every status, as the seller's inventory ledger. */
    private suspend fun refreshSellerListings(projectId: String? = null) {
        val target = projectId ?: _state.value.batchesProjectId.ifBlank { _state.value.listProjectId }
        if (target.isBlank()) {
            _state.update { it.copy(sellerListings = LoadState.Success(emptyList())) }
            return
        }
        _state.update { it.copy(sellerListings = LoadState.Loading) }
        try {
            val listings = repository.projectListings(target)
            _state.update { current ->
                if (current.listProjectId == target || current.batchesProjectId == target) {
                    current.copy(sellerListings = LoadState.Success(listings))
                } else {
                    // A newer project selection is in flight; its own refresh will set the state.
                    current
                }
            }
        } catch (error: Exception) {
            _state.update { it.copy(sellerListings = LoadState.Error(creditServerMessageText(error))) }
        }
    }

    fun selectBatchProject(projectId: String) {
        _state.update { it.copy(batchesProjectId = projectId, batchesError = null) }
        viewModelScope.launch {
            refreshBatches(projectId)
            refreshSellerListings(projectId)
        }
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
                    current.copy(batchesLoading = false, batchesError = creditServerMessageText(error))
                } else current
            }
        }
    }

    /**
     * Fills only the batch reference from the seller's own batch list. The quantity is left for the
     * caller: how much this account may move is a custody fact the server holds, not a batch field.
     */
    fun prefillTransfer(batch: CreditBatchDto) = _state.update {
        it.copy(transferBatchId = batch.id, error = null)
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
                        message = UiText(
                            R.string.cred_msg_transferred,
                            listOf(res.quantityTonnes, res.recipientEmail),
                        ),
                    )
                }
                load()
            } catch (error: Exception) {
                _state.update {
                    it.copy(working = false, error = UiText(R.string.mon_text_raw, listOf(creditServerMessageText(error))))
                }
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
                mapOf("createListingToo" to UiText(R.string.cred_err_listing_toggle_required))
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
                it.copy(
                    listFormErrors = validationErrors,
                    error = UiText(R.string.cred_err_check_fields),
                )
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
                        it.copy(
                            working = false,
                            error = UiText(
                                R.string.cred_err_batch_not_created,
                                listOf(creditServerMessageText(batchError)),
                            ),
                        )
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
                    val reason = creditServerMessageText(listingError)
                    val notice = UiText(
                        R.string.cred_notice_partial_listing_failed,
                        listOf(batchLabel, batchId, reason),
                    )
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

            // The status phrase is folded into each key because UiText cannot nest: the
            // rendered English is the same sentence the templates used to concatenate.
            val summary = if (current.createListingToo) {
                val publishedImmediately = listingStatus == "active"
                if (retryListingOnly) {
                    UiText(
                        if (publishedImmediately) {
                            R.string.cred_msg_listing_created_active
                        } else {
                            R.string.cred_msg_listing_created_draft
                        },
                        listOf(batchLabel, input.productType.trim(), input.pricePerTonne.trim(), currency),
                    )
                } else {
                    UiText(
                        if (publishedImmediately) {
                            R.string.cred_msg_batch_registered_active
                        } else {
                            R.string.cred_msg_batch_registered_draft
                        },
                        listOf(
                            createdBatch?.registryIssuanceId ?: batchLabel,
                            input.productType.trim(),
                            input.pricePerTonne.trim(),
                            currency,
                        ),
                    )
                }
            } else {
                UiText(
                    R.string.cred_msg_batch_only,
                    listOf(
                        createdBatch?.registryIssuanceId ?: batchLabel,
                        createdBatch?.status.orEmpty(),
                    ),
                )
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
            refreshSellerListings(projectId)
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
                    UiText(R.string.cred_msg_dismissed, listOf(label))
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
                        message = UiText(
                            R.string.cred_msg_certificate_uploaded,
                            listOf(
                                updated.certificateName ?: picked.fileName,
                                (updated.certificateSha256 ?: localHash).take(16),
                            ),
                        ),
                    )
                }
                refreshBatches(batch.projectId)
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        error = UiText(
                            R.string.cred_err_certificate_upload_failed,
                            listOf(creditServerMessageText(error)),
                        )
                    )
                }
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
                        message = item.descriptionText,
                    )
                }
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        error = UiText(
                            R.string.cred_err_certificate_download_failed,
                            listOf(creditServerMessageText(error)),
                        )
                    )
                }
            } finally {
                _state.update { it.copy(certificateWorkingId = null) }
            }
        }
    }

    fun reportCertificateActionError(text: UiText) {
        _state.update { it.copy(error = text) }
    }

}

/** Chooser copy in the language picked inside the app, not the device default. */
private val Context.appCopy: android.content.res.Resources
    get() = LocalePreferences.wrapContext(this).resources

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
        ?: throw IllegalArgumentException(
            context.appCopy.getString(
                R.string.cred_err_certificate_type,
                providerMime ?: context.appCopy.getString(R.string.cred_word_unknown_type),
            ),
        )

    if (declaredSize != null && declaredSize!! > MAX_CERTIFICATE_BYTES) {
        throw IllegalArgumentException(context.appCopy.getString(R.string.cred_err_certificate_too_large))
    }

    val output = ByteArrayOutputStream()
    val input = context.contentResolver.openInputStream(uri)
        ?: throw IllegalArgumentException(context.appCopy.getString(R.string.cred_err_certificate_unreadable))
    input.use { stream ->
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            if (output.size().toLong() > MAX_CERTIFICATE_BYTES) {
                throw IllegalArgumentException(context.appCopy.getString(R.string.cred_err_certificate_too_large))
            }
        }
    }
    val bytes = output.toByteArray()
    validateCertificateUpload(mimeType, rawName, bytes.size.toLong())?.let {
        throw CopyFailure(it)
    }
    return PickedCertificate(bytes = bytes, fileName = rawName, mimeType = mimeType)
}

private fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** The message the API body carried, composed the way the surface has always shown it, or null. */
private fun serverStatedError(error: HttpException): String? {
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
    if (message.isNullOrBlank()) return null
    return if (!code.isNullOrBlank()) "$message ($code)" else message
}

/**
 * What the server stated rides through verbatim; only the sentence this app supplies when the body is
 * empty names a resource, so a language switch re-renders it.
 */
internal fun creditServerMessageText(error: Throwable): UiText {
    if (error !is HttpException) return error.readableMessageText()
    return serverStatedError(error)?.let { uiLiteral(it) }
        ?: UiText(R.string.common_err_http, listOf(error.code()))
}
