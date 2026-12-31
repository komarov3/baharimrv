package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.AmountDto
import ke.co.baharilink.baharimrv.data.remote.ListingDto
import ke.co.baharilink.baharimrv.data.remote.RegistryDto
import ke.co.baharilink.baharimrv.data.remote.UpdateListingRequest
import ke.co.baharilink.baharimrv.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListingEditTest {
    private fun listing(
        productType: String = "registry_issued",
        price: String = "12.50",
        currency: String = "KES",
        status: String = "active",
    ) = ListingDto(
        id = "listing-1",
        batchId = "batch-1",
        projectName = "Mnarani Mangrove",
        vintage = "2026",
        productType = productType,
        status = status,
        registry = RegistryDto(name = "Verra", status = "issued", reference = "VCS-1"),
        availableTonnes = "40",
        pricePerTonne = AmountDto(amount = price, currency = currency),
        mode = "live",
    )

    @Test fun `a patch of blanks carries nothing the server would act on`() {
        assertFalse(UpdateListingRequest().hasListedField())
        assertFalse(UpdateListingRequest(productType = " ", pricePerTonne = "", currency = null, status = "  ").hasListedField())
        assertTrue(UpdateListingRequest(status = "paused").hasListedField())
        assertTrue(UpdateListingRequest(pricePerTonne = "0").hasListedField())
    }

    @Test fun `re-sending the listing unchanged is a no-op not a write`() {
        val current = listing()
        assertNull(listingEditRequest(current, listingEditInputFrom(current)))
        // Whitespace and casing are how a form re-reads the same value, not how a seller edits it.
        assertNull(listingEditRequest(current, ListingEditFormInput(" registry_issued ", "12.50", "kes", "ACTIVE")))
    }

    @Test fun `an equal price written differently is unchanged`() {
        val current = listing(price = "12.50")
        assertNull(listingEditRequest(current, ListingEditFormInput(pricePerTonne = "12.5")))
        assertNull(listingEditRequest(current, ListingEditFormInput(pricePerTonne = "12.500")))
        assertEquals("13", listingEditRequest(current, ListingEditFormInput(pricePerTonne = "13"))?.pricePerTonne)
    }

    @Test fun `only the changed field is sent`() {
        val request = listingEditRequest(listing(), ListingEditFormInput(status = "paused"))
        assertEquals(UpdateListingRequest(status = "paused"), request)
        assertNull(request?.productType)
        assertNull(request?.pricePerTonne)
        assertNull(request?.currency)

        val priceOnly = listingEditRequest(listing(), ListingEditFormInput(pricePerTonne = "900"))
        assertEquals(UpdateListingRequest(pricePerTonne = "900"), priceOnly)
    }

    @Test fun `currency is normalised the way the server normalises it`() {
        val request = listingEditRequest(listing(), ListingEditFormInput(currency = " usd "))
        assertEquals("USD", request?.currency)
    }

    @Test fun `a cleared field is absent rather than an empty patch`() {
        // The server treats a blank as "unchanged", so a cleared price must not be sent as "".
        val request = listingEditRequest(listing(), ListingEditFormInput(pricePerTonne = "  ", status = "delisted"))
        assertNull(request?.pricePerTonne)
        assertEquals("delisted", request?.status)
    }

    @Test fun `prefill keeps the stored price text and lower-cases the status`() {
        val input = listingEditInputFrom(listing(price = "12.50", status = "ACTIVE"))
        assertEquals(
            ListingEditFormInput(productType = "registry_issued", pricePerTonne = "12.50", currency = "KES", status = "active"),
            input,
        )
    }

    @Test fun `an edit may pause or delist a live offer`() {
        for (status in LISTING_EDIT_STATUSES) {
            val errors = validateListingEditFields(
                ListingEditFormInput(productType = "registry_issued", pricePerTonne = "12.50", currency = "KES", status = status),
            )
            assertTrue("$status should be editable: $errors", errors.isEmpty())
        }
        assertTrue(normalizeListingStatus("  Paused ") == "paused")
    }

    @Test fun `create-only statuses are not silently widened and vice versa`() {
        // The create path legitimately rejects `paused`; the edit path must not inherit that rejection.
        val createErrors = validateCreditListingFields(
            CreditBatchFormInput(createListing = true, productType = "registry_issued", pricePerTonne = "12.50", currency = "KES", listingStatus = "paused"),
        )
        assertTrue(createErrors.containsKey(CREDIT_FIELD_LISTING_STATUS))

        val editErrors = validateListingEditFields(ListingEditFormInput(status = "paused"))
        assertFalse(editErrors.containsKey(LISTING_FIELD_STATUS))
    }

    @Test fun `an unknown lifecycle word is rejected on its own field`() {
        val errors = validateListingEditFields(ListingEditFormInput(status = "sold"))
        assertEquals(UiText(R.string.cred_err_listing_edit_status), errors[LISTING_FIELD_STATUS])
    }

    @Test fun `edit reuses the create rules for product type price and currency`() {
        val errors = validateListingEditFields(
            ListingEditFormInput(productType = "voluntary", pricePerTonne = "-5", currency = "K"),
        )
        assertEquals(UiText(R.string.cf_err_product_type), errors[LISTING_FIELD_PRODUCT_TYPE])
        assertEquals(UiText(R.string.cf_err_price_positive), errors[LISTING_FIELD_PRICE])
        assertEquals(UiText(R.string.cf_err_currency_iso), errors[LISTING_FIELD_CURRENCY])
        assertFalse(errors.containsKey(CREDIT_FIELD_LISTING_STATUS))
    }
}
