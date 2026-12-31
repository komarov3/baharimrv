package ke.co.baharilink.baharimrv.ui.components

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.AmountDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FormattingTest {
    @Test
    fun ledgerLabelsNeverInventIotaForSandboxData() {
        assertEquals(R.string.chain_label_iota_testnet, chainNetworkLabelRes("iota_testnet"))
        assertEquals(R.string.chain_label_iota_mainnet, chainNetworkLabelRes("iota_mainnet"))
        assertEquals(R.string.chain_label_iota, chainNetworkLabelRes("iota"))
        assertEquals(R.string.chain_label_sandbox, chainNetworkLabelRes("sandbox"))
        assertEquals(R.string.chain_label_sandbox, chainNetworkLabelRes("some_future_mode"))
        assertEquals(R.string.chain_label_unavailable, chainNetworkLabelRes(null))
        assertEquals(R.string.chain_label_unavailable, chainNetworkLabelRes(""))
        // A sandbox value may never resolve to an IOTA resource, whichever wording is current.
        assertTrue(
            chainNetworkLabelRes("sandbox") != chainNetworkLabelRes("iota_mainnet") &&
                chainNetworkLabelRes("") != chainNetworkLabelRes("iota"),
        )
    }

    @Test
    fun amountsStayDecimalAndNeverUseExponentialNotation() {
        assertEquals("1234.56 KES", formatAmount(AmountDto("1234.560000", "KES"), "Unavailable"))
        assertEquals("1000000 KES", formatAmount(AmountDto("1000000", "KES"), "Unavailable"))
        assertEquals("0.1 USD", formatAmount(AmountDto("0.10", "USD"), "Unavailable"))
        assertEquals("Unavailable", formatAmount(null, "Unavailable"))
    }

    @Test
    fun instantsRenderOrFallBackToTheRawValue() {
        assertEquals("timestamp unavailable", formatInstant(null, "timestamp unavailable"))
        assertEquals("not-a-timestamp", formatInstant("not-a-timestamp", "timestamp unavailable"))
        assertTrue(formatInstant("2024-10-26T18:13:20Z", "timestamp unavailable").contains("2024"))
    }

    @Test
    fun groupingOnlyEverTouchesAPlainNumber() {
        assertEquals("18,400", groupThousands("18400"))
        assertEquals("1,234,567", groupThousands("1234567"))
        assertEquals("-40,532", groupThousands("-40532"))
        assertEquals("1,000.25", groupThousands("1000.25"))
    }

    @Test
    fun groupingPreservesTheServerStringExactlyWhereItIsNotNumeric() {
        // Sentinels, unit suffixes, pre-grouped values and short numbers are returned untouched,
        // so grouping can never rewrite a value a reviewer reads as authoritative.
        assertEquals("—", groupThousands("—"))
        assertEquals("", groupThousands(""))
        assertEquals("12.4 ha", groupThousands("12.4 ha"))
        assertEquals("18400 ha", groupThousands("18400 ha"))
        assertEquals("1,234", groupThousands("1,234"))
        assertEquals("Unavailable", groupThousands("Unavailable"))
        assertEquals("0.000", groupThousands("0.000"))
        assertEquals("12.400", groupThousands("12.400"))
    }
}
