package ke.co.baharilink.baharimrv.ui.marketplace

import androidx.compose.ui.res.stringResource
import java.math.BigDecimal
import ke.co.baharilink.baharimrv.data.remote.HoldingDto
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.ListingDto
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.uiLiteral

/**
 * The buyer's filter form and the decisions around it that do not need a composable, a
 * coroutine, or a network. Kept apart from the screen so each rule can be tested against
 * the server's own behaviour rather than against a rendered frame.
 */

/** The server's two product types. Anything else in a response is passed through unedited. */
const val PRODUCT_TYPE_FORWARD = "forward"
const val PRODUCT_TYPE_REGISTRY_ISSUED = "registry_issued"

/** A forward reservation is cancellable only while the server still holds it as reserved. */
const val FORWARD_STATUS_RESERVED = "reserved"

/** One selectable filter value: what is sent, and what the chip says. */
data class FilterOption(val value: String, val label: String)

/**
 * Buyer inventory filters, named after the query parameters `GET /marketplace/listings`
 * reads. There is deliberately no status field: the handler hardcodes active listings.
 */
data class MarketplaceFilters(
    val search: String = "",
    val projectId: String = "",
    val productType: String = "",
    val vintage: String = "",
    val minPrice: String = "",
    val maxPrice: String = "",
) {
    /**
     * Field-level problems, keyed by field name. Both numeric guards matter: the listings
     * handler *silently drops* a vintage it cannot parse (the buyer would be shown the whole
     * inventory and read it as "these match"), while an unparseable price is a 400.
     */
    fun validationErrors(): Map<String, UiText> = buildMap {
        val vintageValue = vintage.trim()
        if (vintageValue.isNotEmpty() && parseVintage(vintageValue) == null) {
            put("vintage", UiText(R.string.market_err_vintage))
        }
        val min = minPrice.trim()
        val max = maxPrice.trim()
        val minDecimal = parsePrice(min)
        val maxDecimal = parsePrice(max)
        if (min.isNotEmpty() && minDecimal == null) {
            put("minPrice", UiText(R.string.market_err_min_price_format))
        } else if (minDecimal != null && minDecimal.signum() < 0) {
            put("minPrice", UiText(R.string.market_err_negative_price))
        }
        if (max.isNotEmpty() && maxDecimal == null) {
            put("maxPrice", UiText(R.string.market_err_max_price_format))
        } else if (maxDecimal != null && maxDecimal.signum() < 0) {
            put("maxPrice", UiText(R.string.market_err_negative_price))
        }
        if (minDecimal != null && maxDecimal != null && minDecimal > maxDecimal) {
            put("minPrice", UiText(R.string.market_err_min_above_max))
        }
    }

    fun isValid(): Boolean = validationErrors().isEmpty()

    /**
     * Exactly the query parameters to send. Blank fields are absent rather than empty, and an
     * invalid field is dropped so a half-typed value can never change what the server returns
     * behind the buyer's back. The server compares a price without regard to currency.
     */
    fun toQueryMap(): Map<String, String> {
        val errors = validationErrors()
        return buildMap {
            search.trim().takeIf { it.isNotEmpty() }?.let { put("search", it) }
            projectId.trim().takeIf { it.isNotEmpty() }?.let { put("projectId", it) }
            productType.trim().takeIf { it.isNotEmpty() }?.let { put("productType", it) }
            vintage.trim().takeIf { it.isNotEmpty() && "vintage" !in errors }
                ?.let { put("vintage", parseVintage(it)!!.toString()) }
            minPrice.trim().takeIf { it.isNotEmpty() && "minPrice" !in errors }?.let { put("minPrice", it) }
            maxPrice.trim().takeIf { it.isNotEmpty() && "maxPrice" !in errors }?.let { put("maxPrice", it) }
        }
    }

    /** How many filters are actually narrowing the server's response. */
    fun activeCount(): Int = toQueryMap().size

    fun isFiltered(): Boolean = activeCount() > 0
}

/** Plain decimal only: no thousands separators, no currency token, no exponent. */
internal fun parsePrice(raw: String): BigDecimal? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || !PLAIN_DECIMAL.matches(trimmed)) return null
    return runCatching { BigDecimal(trimmed) }.getOrNull()
}

/** The handler ignores anything `strconv.Atoi` rejects, so the same limit is applied here. */
internal fun parseVintage(raw: String): Int? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.length > 4 || !trimmed.all { it.isDigit() }) return null
    val parsed = trimmed.toIntOrNull() ?: return null
    return parsed.takeIf { it > 0 }
}

private val PLAIN_DECIMAL = Regex("""\d+(\.\d+)?""")

/**
 * Only a `forward` listing accepts a pre-issuance reservation; the server answers any other
 * product type with a validation error. Filtering the choice list here keeps the sheet honest.
 */
fun acceptsForwardReservation(listing: ListingDto): Boolean =
    listing.productType.trim() == PRODUCT_TYPE_FORWARD

/** Mirrors the server's own gate: `status != "reserved"` is refused with 422. */
fun forwardCancelEligible(status: String): Boolean = status.trim() == FORWARD_STATUS_RESERVED

/** The tonnage words a holding supplies to the retirement sheet, with no maths on this device. */
data class RetirePrefill(val batchId: String, val quantityTonnes: String, val label: String)

fun retirePrefill(holding: HoldingDto): RetirePrefill = RetirePrefill(
    batchId = holding.batchId.trim(),
    // The server caps a retirement at what this account holds, so the holding is the honest default.
    quantityTonnes = holding.ownedTonnes.trim(),
    label = "${holding.projectName.trim()} · ${holding.vintage.trim()}",
)

/**
 * Project choices are built from listings the server has already returned, never from
 * `/projects`, which a buyer is not entitled to read. Options accumulate across filtered
 * loads so applying a filter cannot shrink the picker that clears it.
 */
fun mergeProjectOptions(existing: List<FilterOption>, listings: List<ListingDto>): List<FilterOption> {
    val merged = existing.toMutableList()
    listings.forEach { listing ->
        val id = listing.projectId.trim()
        if (id.isNotEmpty() && merged.none { it.value == id }) {
            merged += FilterOption(id, listing.projectName.trim().ifEmpty { id })
        }
    }
    return merged.sortedBy { it.label }
}

/** Vintage choices, newest first, accumulated the same way as the project choices. */
fun mergeVintageOptions(existing: List<String>, listings: List<ListingDto>): List<String> {
    val merged = (existing + listings.map { it.vintage.trim() }).filter { it.isNotEmpty() }.distinct()
    return merged.sortedByDescending { parseVintage(it) ?: Int.MIN_VALUE }
}

/** Product types seen in the returned inventory, with the server's documented pair first. */
fun mergeProductTypeOptions(existing: List<String>, listings: List<ListingDto>): List<String> {
    val seen = (existing + listings.map { it.productType.trim() }).filter { it.isNotEmpty() }.toSet()
    val ordered = (listOf(PRODUCT_TYPE_REGISTRY_ISSUED, PRODUCT_TYPE_FORWARD) + seen).distinct().toMutableList()
    ordered.removeAll { it !in seen }
    return ordered
}

/** The session's own role code, in words. An unknown code is printed, never guessed at. */
fun sessionRoleLabel(code: String): UiText = when (code.trim().lowercase()) {
    "" -> UiText(R.string.market_role_unavailable)
    "carbon_buyer" -> UiText(R.string.market_role_carbon_buyer)
    "project_manager" -> UiText(R.string.market_role_project_manager)
    "platform_administrator" -> UiText(R.string.market_role_platform_admin)
    "finance_operator" -> UiText(R.string.market_role_finance_operator)
    "field_monitor" -> UiText(R.string.market_role_field_monitor)
    "independent_verifier" -> UiText(R.string.market_role_independent_verifier)
    else -> uiLiteral(code.trim().replace('_', ' ').replaceFirstChar { it.uppercase() })
}

/** Whether a payment has settled enough for the receipt and holdings rows to be re-read. */
fun paymentAwaitsVerification(status: String): Boolean =
    status.trim().lowercase() == "pending_payment"
