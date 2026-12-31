package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.ListingDto
import ke.co.baharilink.baharimrv.data.remote.UpdateListingRequest
import ke.co.baharilink.baharimrv.ui.UiText

/**
 * The edit-listing form. Every field is optional on the wire — `PATCH /api/v1/marketplace/listings
 * /{id}` ignores a blank one — so the sheet starts from the listing as the server holds it and only
 * what the seller changed is sent.
 */
data class ListingEditFormInput(
    val productType: String = "",
    val pricePerTonne: String = "",
    val currency: String = "",
    val status: String = "",
)

const val LISTING_FIELD_PRODUCT_TYPE = "productType"
const val LISTING_FIELD_PRICE = "pricePerTonne"
const val LISTING_FIELD_CURRENCY = "currency"
const val LISTING_FIELD_STATUS = "status"

/**
 * The lifecycle words `UpdateListing` accepts. Creating a listing is narrower — `draft` or `active`
 * only, which is what [CREDIT_LISTING_STATUSES] carries — so an edit can pause or delist a live
 * offer without that being a create.
 */
val LISTING_EDIT_STATUSES = setOf("draft", "active", "paused", "delisted")

fun normalizeListingStatus(raw: String): String = raw.trim().lowercase()

/**
 * Reuses the create-listing rules verbatim for product type, price and currency so the two sheets
 * cannot drift: [validateCreditListingFields] is called with `createListing = true`, which is the
 * only branch that runs those three checks. Its `listingStatus` verdict is dropped and replaced by
 * [LISTING_EDIT_STATUSES], because the create path rejects `paused` and `delisted` legitimately.
 */
fun validateListingEditFields(input: ListingEditFormInput): Map<String, UiText> {
    val createErrors = validateCreditListingFields(
        CreditBatchFormInput(
            createListing = true,
            productType = input.productType,
            pricePerTonne = input.pricePerTonne,
            currency = input.currency,
            listingStatus = creditListingStatus(publishImmediately = false),
        ),
    ).filterKeys { it != CREDIT_FIELD_LISTING_STATUS }

    val errors = linkedMapOf<String, UiText>()
    errors.putAll(createErrors)
    if (normalizeListingStatus(input.status) !in LISTING_EDIT_STATUSES) {
        errors[LISTING_FIELD_STATUS] = UiText(R.string.cred_err_listing_edit_status)
    }
    return errors
}

/** The listing as stored, in the same shape the form holds, so a sheet can be prefilled. */
fun listingEditInputFrom(listing: ListingDto): ListingEditFormInput = ListingEditFormInput(
    productType = listing.productType,
    pricePerTonne = listing.pricePerTonne.amount,
    currency = listing.pricePerTonne.currency,
    status = normalizeListingStatus(listing.status),
)

/**
 * Only the fields that differ from [current], already normalised the way the server normalises them
 * (currency upper-cased, status lower-cased, everything trimmed). Returns null when nothing changed:
 * `UpdateListing` answers an empty patch with a 422 "no fields provided to update", so a no-op tap
 * is stopped here and explained instead of being sent as an error.
 */
fun listingEditRequest(current: ListingDto, input: ListingEditFormInput): UpdateListingRequest? {
    val productType = input.productType.trim().takeIf { it.isNotBlank() }
        ?.takeIf { !it.equals(current.productType.trim(), ignoreCase = true) }
    val price = input.pricePerTonne.trim().takeIf { it.isNotBlank() }
        ?.takeIf { !isSameMoneyAmount(it, current.pricePerTonne.amount) }
    val currency = normalizeCurrencyCode(input.currency).takeIf { it.isNotEmpty() }
        ?.takeIf { !it.equals(normalizeCurrencyCode(current.pricePerTonne.currency), ignoreCase = true) }
    val status = normalizeListingStatus(input.status).takeIf { it.isNotBlank() }
        ?.takeIf { !it.equals(normalizeListingStatus(current.status), ignoreCase = true) }
    if (productType == null && price == null && currency == null && status == null) return null
    return UpdateListingRequest(
        productType = productType,
        pricePerTonne = price,
        currency = currency,
        status = status,
    )
}

/**
 * Whether a patch carries anything the server would act on. A field the seller cleared counts as
 * absent here, because `UpdateListing` treats a blank as "unchanged" — sending only blanks is
 * rejected with "no fields provided to update".
 */
fun UpdateListingRequest.hasListedField(): Boolean = listOf(
    productType, pricePerTonne, currency, status,
).any { !it.isNullOrBlank() }

/**
 * Decimal equality on the two strings: `12.50` and `12.5` are the same price, and sending the edit
 * anyway would write a byte-identical row and report a change that did not happen.
 */
private fun isSameMoneyAmount(candidate: String, current: String): Boolean {
    val left = candidate.toBigDecimalOrNull() ?: return candidate == current
    val right = current.toBigDecimalOrNull() ?: return candidate == current
    return left.compareTo(right) == 0
}
