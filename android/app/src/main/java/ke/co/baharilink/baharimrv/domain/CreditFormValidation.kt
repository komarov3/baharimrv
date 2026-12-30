package ke.co.baharilink.baharimrv.domain

import java.time.Year

/** Pure input model for registering a credit batch and optionally listing it. */
data class CreditBatchFormInput(
    val projectId: String = "",
    val registryName: String = "",
    val registryIssuanceId: String = "",
    val vintage: String = "",
    val serialStart: String = "",
    val serialEnd: String = "",
    val quantityTonnes: String = "",
    val createListing: Boolean = false,
    val productType: String = "registry_issued",
    val pricePerTonne: String = "",
    val currency: String = "USD",
    val listingStatus: String = "draft",
)

const val CREDIT_FIELD_PROJECT = "projectId"
const val CREDIT_FIELD_REGISTRY_NAME = "registryName"
const val CREDIT_FIELD_ISSUANCE_ID = "registryIssuanceId"
const val CREDIT_FIELD_VINTAGE = "vintage"
const val CREDIT_FIELD_SERIAL_START = "serialStart"
const val CREDIT_FIELD_SERIAL_END = "serialEnd"
const val CREDIT_FIELD_QUANTITY = "quantityTonnes"
const val CREDIT_FIELD_PRODUCT_TYPE = "productType"
const val CREDIT_FIELD_PRICE = "pricePerTonne"
const val CREDIT_FIELD_CURRENCY = "currency"
const val CREDIT_FIELD_LISTING_STATUS = "listingStatus"

val CREDIT_PRODUCT_TYPES = setOf("registry_issued", "forward")
val CREDIT_LISTING_STATUSES = setOf("draft", "active")
val CERTIFICATE_ALLOWED_MIME_TYPES = setOf("application/pdf", "image/png", "image/jpeg")
const val MAX_CERTIFICATE_BYTES: Long = 25L * 1024L * 1024L

fun normalizeCurrencyCode(raw: String): String = raw.trim().uppercase()

fun isValidCurrencyCode(raw: String): Boolean =
    normalizeCurrencyCode(raw).matches(Regex("^[A-Z]{3}$"))

/** Backend CreateListing accepts initial status "draft" or "active" only. */
fun creditListingStatus(publishImmediately: Boolean): String =
    if (publishImmediately) "active" else "draft"

/**
 * A retry with a recorded pending batch ID must not register a second batch (which
 * would fail on duplicate registryIssuanceId); it only creates the listing.
 */
fun shouldCreateBatch(pendingCreatedBatchId: String?): Boolean =
    pendingCreatedBatchId.isNullOrBlank()

fun validateCreditBatchFields(
    input: CreditBatchFormInput,
    currentYear: Int = Year.now().value,
    existingIssuanceIds: Collection<String> = emptyList(),
): Map<String, String> {
    val errors = linkedMapOf<String, String>()
    if (input.projectId.isBlank()) errors[CREDIT_FIELD_PROJECT] = "Project ID is required."
    if (input.registryName.isBlank()) errors[CREDIT_FIELD_REGISTRY_NAME] = "Registry name is required."
    if (input.registryIssuanceId.isBlank()) {
        errors[CREDIT_FIELD_ISSUANCE_ID] = "Registry issuance ID is required."
    } else if (existingIssuanceIds.any { it.trim().equals(input.registryIssuanceId.trim(), ignoreCase = true) }) {
        errors[CREDIT_FIELD_ISSUANCE_ID] = "A batch with registry issuance ID ${input.registryIssuanceId.trim()} already exists in the loaded batches."
    }
    val vintage = input.vintage.trim().toIntOrNull()
    if (vintage == null || vintage < 2000 || vintage > currentYear + 1) {
        errors[CREDIT_FIELD_VINTAGE] = "Vintage must be between 2000 and ${currentYear + 1}."
    }
    if (input.serialStart.isBlank()) errors[CREDIT_FIELD_SERIAL_START] = "Serial start is required."
    if (input.serialEnd.isBlank()) errors[CREDIT_FIELD_SERIAL_END] = "Serial end is required."
    val quantity = input.quantityTonnes.trim().toBigDecimalOrNull()
    if (quantity == null || quantity.signum() <= 0) {
        errors[CREDIT_FIELD_QUANTITY] = "Quantity must be a positive decimal."
    }
    return errors
}

fun validateCreditListingFields(input: CreditBatchFormInput): Map<String, String> {
    val errors = linkedMapOf<String, String>()
    if (input.productType.trim() !in CREDIT_PRODUCT_TYPES) {
        errors[CREDIT_FIELD_PRODUCT_TYPE] = "Product type must be registry_issued or forward."
    }
    val price = input.pricePerTonne.trim().toBigDecimalOrNull()
    if (price == null || price.signum() <= 0) {
        errors[CREDIT_FIELD_PRICE] = "Price per tonne must be a positive decimal."
    }
    if (input.currency.isBlank()) {
        errors[CREDIT_FIELD_CURRENCY] = "Currency is required (3-letter ISO code)."
    } else if (!isValidCurrencyCode(input.currency)) {
        errors[CREDIT_FIELD_CURRENCY] = "Currency must be a 3-letter ISO code such as USD or KES."
    }
    if (input.listingStatus !in CREDIT_LISTING_STATUSES) {
        errors[CREDIT_FIELD_LISTING_STATUS] = "Initial listing status must be draft or active."
    }
    return errors
}

fun validateCreditForm(
    input: CreditBatchFormInput,
    currentYear: Int = Year.now().value,
    existingIssuanceIds: Collection<String> = emptyList(),
): Map<String, String> = buildMap {
    putAll(validateCreditBatchFields(input, currentYear, existingIssuanceIds))
    if (input.createListing) putAll(validateCreditListingFields(input))
}

/**
 * Resolves and validates a picked certificate's MIME type and byte size. The server
 * enforces a 25 MB file ceiling; client pickers restrict to PDF, PNG and JPEG.
 */
fun resolveCertificateMimeType(mimeType: String?, fileName: String): String? {
    val cleanMime = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    val normalizedMime = if (cleanMime == "image/jpg") "image/jpeg" else cleanMime
    if (normalizedMime in CERTIFICATE_ALLOWED_MIME_TYPES) return normalizedMime
    if (normalizedMime.isNotBlank() && normalizedMime != "application/octet-stream") return null
    return when (fileName.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        else -> null
    }
}

fun validateCertificateUpload(mimeType: String?, fileName: String, sizeBytes: Long): String? {
    val resolvedMime = resolveCertificateMimeType(mimeType, fileName)
        ?: return "Certificate must be a PDF, PNG, or JPEG file."
    if (sizeBytes <= 0L) return "Certificate file is empty."
    if (sizeBytes > MAX_CERTIFICATE_BYTES) return "Certificate exceeds the 25 MB limit."
    return null
}
