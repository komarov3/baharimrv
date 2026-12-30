package ke.co.baharilink.baharimrv

import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_CURRENCY
import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_ISSUANCE_ID
import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_PRICE
import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_PRODUCT_TYPE
import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_QUANTITY
import ke.co.baharilink.baharimrv.domain.CREDIT_FIELD_VINTAGE
import ke.co.baharilink.baharimrv.domain.CreditBatchFormInput
import ke.co.baharilink.baharimrv.domain.MAX_CERTIFICATE_BYTES
import ke.co.baharilink.baharimrv.domain.creditListingStatus
import ke.co.baharilink.baharimrv.domain.normalizeCurrencyCode
import ke.co.baharilink.baharimrv.domain.resolveCertificateMimeType
import ke.co.baharilink.baharimrv.domain.shouldCreateBatch
import ke.co.baharilink.baharimrv.domain.validateCertificateUpload
import ke.co.baharilink.baharimrv.domain.validateCreditForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreditFormValidationTest {
    private val currentYear = 2026

    private fun validInput() = CreditBatchFormInput(
        projectId = "project-1",
        registryName = "Verra",
        registryIssuanceId = "VCS-12345",
        vintage = "2025",
        serialStart = "1000",
        serialEnd = "1999",
        quantityTonnes = "1000",
        createListing = true,
        productType = "registry_issued",
        pricePerTonne = "25.50",
        currency = "USD",
        listingStatus = "draft",
    )

    @Test
    fun completeBatchAndListingFormPasses() {
        assertTrue(validateCreditForm(validInput(), currentYear).isEmpty())
    }

    @Test
    fun vintageBoundsUseCurrentYearPlusOne() {
        assertTrue(validateCreditForm(validInput().copy(vintage = "1999"), currentYear).containsKey(CREDIT_FIELD_VINTAGE))
        assertTrue(validateCreditForm(validInput().copy(vintage = "2028"), currentYear).containsKey(CREDIT_FIELD_VINTAGE))
        assertTrue(validateCreditForm(validInput().copy(vintage = "abcd"), currentYear).containsKey(CREDIT_FIELD_VINTAGE))
        assertTrue(validateCreditForm(validInput().copy(vintage = ""), currentYear).containsKey(CREDIT_FIELD_VINTAGE))
        assertTrue(validateCreditForm(validInput().copy(vintage = "2027"), currentYear).isEmpty())
        assertTrue(validateCreditForm(validInput().copy(vintage = "2000"), currentYear).isEmpty())
    }

    @Test
    fun requiredRegistryAndSerialFieldsCannotBeBlank() {
        assertTrue(validateCreditForm(validInput().copy(registryIssuanceId = "  "), currentYear).containsKey(CREDIT_FIELD_ISSUANCE_ID))
        assertTrue(
            validateCreditForm(
                validInput().copy(registryIssuanceId = "vcs-12345"),
                currentYear,
                existingIssuanceIds = listOf("VCS-12345"),
            ).containsKey(CREDIT_FIELD_ISSUANCE_ID),
        )
        assertTrue(validateCreditForm(validInput().copy(registryName = ""), currentYear).containsKey("registryName"))
        assertTrue(validateCreditForm(validInput().copy(serialStart = ""), currentYear).containsKey("serialStart"))
        assertTrue(validateCreditForm(validInput().copy(serialEnd = ""), currentYear).containsKey("serialEnd"))
    }

    @Test
    fun quantityMustBePositiveDecimal() {
        for (bad in listOf("0", "0.0", "-5", "abc", "NaN", "")) {
            assertTrue("quantity '$bad'", validateCreditForm(validInput().copy(quantityTonnes = bad), currentYear).containsKey(CREDIT_FIELD_QUANTITY))
        }
        assertTrue(validateCreditForm(validInput().copy(quantityTonnes = "0.001"), currentYear).isEmpty())
    }

    @Test
    fun listingFieldsAreRequiredOnlyWhenListingRequested() {
        val batchOnly = validInput().copy(createListing = false, pricePerTonne = "", currency = "")
        assertTrue(validateCreditForm(batchOnly, currentYear).isEmpty())

        for (badPrice in listOf("", "0", "-2", "xyz")) {
            assertTrue(validateCreditForm(validInput().copy(pricePerTonne = badPrice), currentYear).containsKey(CREDIT_FIELD_PRICE))
        }
        assertTrue(validateCreditForm(validInput().copy(productType = " "), currentYear).containsKey(CREDIT_FIELD_PRODUCT_TYPE))
        assertTrue(validateCreditForm(validInput().copy(productType = "unknown"), currentYear).containsKey(CREDIT_FIELD_PRODUCT_TYPE))
    }

    @Test
    fun currencyNormalizesLowercaseAndRejectsBlankOrMalformedCodes() {
        assertEquals("USD", normalizeCurrencyCode("usd"))
        assertTrue(validateCreditForm(validInput().copy(currency = "usd"), currentYear).isEmpty())
        assertTrue(validateCreditForm(validInput().copy(currency = "kes"), currentYear).isEmpty())
        for (bad in listOf("", "   ", "US", "USDD", "U1D")) {
            assertTrue("currency '$bad'", validateCreditForm(validInput().copy(currency = bad), currentYear).containsKey(CREDIT_FIELD_CURRENCY))
        }
    }

    @Test
    fun listingStatusSelectionMapsExplicitlyToBackendStatuses() {
        assertEquals("draft", creditListingStatus(false))
        assertEquals("active", creditListingStatus(true))
        assertTrue(creditListingStatus(false) in setOf("draft", "active"))
        assertTrue(creditListingStatus(true) in setOf("draft", "active"))
        assertTrue(validateCreditForm(validInput().copy(listingStatus = "paused"), currentYear).containsKey("listingStatus"))
    }

    @Test
    fun retryDecisionSkipsBatchCreationWhenBatchAlreadyExists() {
        assertTrue(shouldCreateBatch(null))
        assertTrue(shouldCreateBatch(""))
        assertTrue(shouldCreateBatch("   "))
        assertFalse(shouldCreateBatch("batch-123"))
    }

    @Test
    fun certificateValidationChecksTypeAndTwentyFiveMegabyteLimit() {
        assertEquals("application/pdf", resolveCertificateMimeType("application/pdf; charset=binary", "cert.pdf"))
        assertEquals("image/png", resolveCertificateMimeType("image/png", "cert.png"))
        assertEquals("image/jpeg", resolveCertificateMimeType(null, "cert.jpeg"))
        assertNull(validateCertificateUpload("application/pdf", "cert.pdf", MAX_CERTIFICATE_BYTES))
        assertNotNull(validateCertificateUpload("application/pdf", "cert.pdf", MAX_CERTIFICATE_BYTES + 1))
        assertNotNull(validateCertificateUpload("application/pdf", "cert.pdf", 0))
        assertNotNull(validateCertificateUpload("text/plain", "cert.txt", 100))
        assertEquals("application/pdf", resolveCertificateMimeType("application/octet-stream", "scan.pdf"))
    }
}
