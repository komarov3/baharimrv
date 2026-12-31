package ke.co.baharilink.baharimrv.ui.marketplace

import androidx.compose.ui.res.stringResource
import ke.co.baharilink.baharimrv.data.remote.AmountDto
import ke.co.baharilink.baharimrv.data.remote.HoldingDto
import ke.co.baharilink.baharimrv.data.remote.ListingDto
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.RegistryDto
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.uiLiteral
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The marketplace screen's non-visual rules: what gets sent to the server as a filter, what is
 * refused before it is sent, and which rows may offer an action. Each expectation is written
 * against the handler's own behaviour, because a filter the server quietly ignores is worse than
 * one it rejects — the buyer reads the whole inventory as "these match".
 */
class MarketplaceFiltersTest {
    @Test
    fun emptyFormSendsNoParametersAtAll() {
        assertEquals(emptyMap<String, String>(), MarketplaceFilters().toQueryMap())
        assertEquals(0, MarketplaceFilters().activeCount())
        assertFalse(MarketplaceFilters().isFiltered())
        assertTrue(MarketplaceFilters().isValid())
    }

    @Test
    fun everyNamedFilterMapsToTheServerParameterOfTheSameName() {
        val filters = MarketplaceFilters(
            search = "  mangrove  ",
            projectId = " p-1 ",
            productType = PRODUCT_TYPE_FORWARD,
            vintage = "2024",
            minPrice = "42.50",
            maxPrice = "120",
        )
        assertEquals(
            mapOf(
                "search" to "mangrove",
                "projectId" to "p-1",
                "productType" to "forward",
                "vintage" to "2024",
                "minPrice" to "42.50",
                "maxPrice" to "120",
            ),
            filters.toQueryMap(),
        )
        assertEquals(6, filters.activeCount())
        assertTrue(filters.isFiltered())
    }

    @Test
    fun blankFieldsAreAbsentRatherThanEmptyParameters() {
        // An empty ?vintage= is a different request from no vintage parameter in some handlers.
        val map = MarketplaceFilters(search = "reef", projectId = "   ", productType = "").toQueryMap()
        assertEquals(setOf("search"), map.keys)
    }

    @Test
    fun vintageIsNormalisedToTheIntegerTheServerParses() {
        val map = MarketplaceFilters(vintage = " 024 ").toQueryMap()
        // "024" is one to four digits and Atoi reads it as 24; sending "024" invites a silent drop.
        assertEquals("24", map["vintage"])
    }

    @Test
    fun unparseableVintageIsNeverSentBecauseTheHandlerSilentlyDropsIt() {
        val filters = MarketplaceFilters(vintage = "20250", search = "reef")
        val errors = filters.validationErrors()
        assertEquals(setOf("vintage"), errors.keys)
        assertFalse(filters.isValid())
        // The search still goes out; only the field that would lie about the result set is dropped.
        assertEquals(mapOf("search" to "reef"), filters.toQueryMap())
    }

    @Test
    fun zeroAndNonNumericVintagesAreRejectedLocally() {
        listOf("0", "0000", "2o24", "-24", "20.24").forEach { raw ->
            assertTrue("vintage '$raw' must not be sent", MarketplaceFilters(vintage = raw).validationErrors().containsKey("vintage"))
        }
    }

    @Test
    fun onlyPlainDecimalsAreAcceptedAsPrices() {
        assertNotNullPrice("42")
        assertNotNullPrice("42.50")
        assertNotNullPrice("0")
        assertNull("thousands separator", parsePrice("1,000"))
        assertNull("currency token", parsePrice("USD 42"))
        assertNull("exponent", parsePrice("1e3"))
        assertNull("sign", parsePrice("-42"))
        assertNull("trailing dot", parsePrice("42."))
        assertNull("leading dot", parsePrice(".5"))
        assertNull("blank", parsePrice("   "))
    }

    private fun assertNotNullPrice(raw: String) {
        assertEquals("plain number $raw", 0, parsePrice(raw)?.compareTo(java.math.BigDecimal(raw)))
    }

    @Test
    fun unparseablePriceIsFlaggedAndNotSent() {
        val filters = MarketplaceFilters(minPrice = "1,000", maxPrice = "200")
        val errors = filters.validationErrors()
        assertTrue(errors.containsKey("minPrice"))
        assertFalse(errors.containsKey("maxPrice"))
        assertEquals(mapOf("maxPrice" to "200"), filters.toQueryMap())
    }

    @Test
    fun invertedRangeIsFlaggedOnTheFieldTheBuyerTypedFirst() {
        val filters = MarketplaceFilters(minPrice = "200", maxPrice = "42")
        val errors = filters.validationErrors()
        assertTrue(errors.containsKey("minPrice"))
        // Nothing can match, so the inverted half is not sent even though it parses.
        assertEquals(mapOf("maxPrice" to "42"), filters.toQueryMap())
    }

    @Test
    fun aCompleteValidFormReportsNoErrors() {
        assertTrue(
            MarketplaceFilters(search = "x", vintage = "2024", minPrice = "1", maxPrice = "2")
                .validationErrors()
                .isEmpty(),
        )
    }

    @Test
    fun onlyForwardListingsAcceptAReservation() {
        assertTrue(acceptsForwardReservation(listing(id = "l1", productType = "forward")))
        assertTrue(acceptsForwardReservation(listing(id = "l2", productType = "  forward ")))
        assertFalse(acceptsForwardReservation(listing(id = "l3", productType = PRODUCT_TYPE_REGISTRY_ISSUED)))
        assertFalse(acceptsForwardReservation(listing(id = "l4", productType = "")))
    }

    @Test
    fun aReservationIsCancellableOnlyWhileTheServerStillHoldsItReserved() {
        assertTrue(forwardCancelEligible("reserved"))
        assertTrue(forwardCancelEligible("  reserved "))
        assertFalse(forwardCancelEligible("issued"))
        assertFalse(forwardCancelEligible("converted"))
        assertFalse(forwardCancelEligible("cancelled"))
        assertFalse(forwardCancelEligible(""))
    }

    @Test
    fun retirementSheetIsPrefilledWithTheServersOwnStrings() {
        val prefill = retirePrefill(
            holding(
                batchId = " b-9 ",
                projectName = "Mikoko Pamoja",
                vintage = "2023",
                ownedTonnes = "12.500",
            ),
        )
        assertEquals("b-9", prefill.batchId)
        // The server's scale survives: 12.500 is not shortened to 12.5 by this device.
        assertEquals("12.500", prefill.quantityTonnes)
        assertEquals("Mikoko Pamoja · 2023", prefill.label)
    }

    @Test
    fun transferSheetIsPrefilledFromTheHoldingNotFromLocalMaths() {
        val prefill = transferPrefill(
            holding(
                batchId = " b-4 ",
                projectName = "Kraka Mangrove",
                vintage = "2022",
                ownedTonnes = "7.000",
            ),
        )
        assertEquals("b-4", prefill.batchId)
        // A transfer is capped by the server at what this account holds, so the held figure is the
        // honest default and its server-side scale stays intact.
        assertEquals("7.000", prefill.quantityTonnes)
        assertEquals("Kraka Mangrove · 2022", prefill.label)
    }

    @Test
    fun projectOptionsAccumulateAndSortWithoutLeakingAnotherProject() {
        val first = mergeProjectOptions(
            emptyList(),
            listOf(listing(id = "l1", projectId = "p-2", projectName = "Ras Moroni"), listing(id = "l2", projectId = "p-1", projectName = "Mikoko Pamoja")),
        )
        assertEquals(listOf("Mikoko Pamoja", "Ras Moroni"), first.map { it.label })
        // A later filtered load may only add choices; it can never remove the one that clears the filter.
        val second = mergeProjectOptions(first, listOf(listing(id = "l3", projectId = "p-2", projectName = "Ras Moroni")))
        assertEquals(first, second)
    }

    @Test
    fun aProjectWithoutANameIsOfferedByItsIdAndAnEmptyProjectIsIgnored() {
        val options = mergeProjectOptions(
            emptyList(),
            listOf(listing(id = "l1", projectId = "p-9", projectName = "   "), listing(id = "l2", projectId = "   ")),
        )
        assertEquals(listOf(FilterOption("p-9", "p-9")), options)
    }

    @Test
    fun vintageOptionsAreNewestFirstAndNonYearsGoLast() {
        val vintages = mergeVintageOptions(listOf("2021"), listOf(listing(id = "l1", vintage = "2024"), listing(id = "l2", vintage = "2023"), listing(id = "l3", vintage = "unknown"), listing(id = "l4", vintage = "  ")))
        assertEquals(listOf("2024", "2023", "2021", "unknown"), vintages)
    }

    @Test
    fun productTypesOfferedAreOnlyTheOnesTheServerActuallyReturned() {
        assertEquals(
            listOf(PRODUCT_TYPE_FORWARD),
            mergeProductTypeOptions(emptyList(), listOf(listing(id = "l1", productType = "forward"))),
        )
        assertEquals(
            listOf(PRODUCT_TYPE_REGISTRY_ISSUED, PRODUCT_TYPE_FORWARD),
            mergeProductTypeOptions(
                emptyList(),
                listOf(listing(id = "l1", productType = "forward"), listing(id = "l2", productType = "registry_issued")),
            ),
        )
        // An unexpected type is passed through, not hidden behind the documented pair.
        assertEquals(
            listOf(PRODUCT_TYPE_REGISTRY_ISSUED, "ex_post"),
            mergeProductTypeOptions(emptyList(), listOf(listing(id = "l1", productType = "ex_post"), listing(id = "l2", productType = "registry_issued"))),
        )
    }

    @Test
    fun sessionRoleIsPrintedInTheServersOwnWords() {
        assertEquals(UiText(R.string.market_role_unavailable), sessionRoleLabel(""))
        assertEquals(UiText(R.string.market_role_unavailable), sessionRoleLabel("   "))
        assertEquals(UiText(R.string.market_role_carbon_buyer), sessionRoleLabel("carbon_buyer"))
        assertEquals(UiText(R.string.market_role_project_manager), sessionRoleLabel("project_manager"))
        // An unknown code is shown, never guessed at: a buyer must not be labelled a manager.
        assertEquals(uiLiteral("Verifier in training"), sessionRoleLabel("verifier_in_training"))
    }

    @Test
    fun onlyAPendingPaymentReadsAsAwaitingVerification() {
        assertTrue(paymentAwaitsVerification("pending_payment"))
        assertTrue(paymentAwaitsVerification(" Pending_Payment "))
        assertFalse(paymentAwaitsVerification("paid"))
        assertFalse(paymentAwaitsVerification("failed"))
        assertFalse(paymentAwaitsVerification(""))
    }

    private fun listing(
        id: String,
        productType: String = PRODUCT_TYPE_REGISTRY_ISSUED,
        projectId: String = "p-1",
        projectName: String = "Mikoko Pamoja",
        vintage: String = "2024",
    ) = ListingDto(
        id = id,
        batchId = "b-$id",
        projectId = projectId,
        projectName = projectName,
        vintage = vintage,
        productType = productType,
        registry = RegistryDto(name = "VCS", status = "verified"),
        availableTonnes = "10",
        pricePerTonne = AmountDto("42.50", "USD"),
        mode = "offchain",
    )

    private fun holding(
        batchId: String,
        projectName: String,
        vintage: String,
        ownedTonnes: String,
    ) = HoldingDto(
        batchId = batchId,
        projectId = "p-1",
        projectName = projectName,
        registryName = "VCS",
        vintage = vintage,
        serialStart = "VCS-1",
        serialEnd = "VCS-9",
        ownedTonnes = ownedTonnes,
        adapterMode = "registry",
        reconciled = true,
    )
}
