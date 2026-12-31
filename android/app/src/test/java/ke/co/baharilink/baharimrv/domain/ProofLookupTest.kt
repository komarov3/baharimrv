package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.uiLiteral
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProofLookupTest {
    private val uuid = "550e8400-e29b-41d4-a716-446655440000"

    @Test fun `raw UUID and safe token parse unchanged`() {
        assertEquals(uuid, parseProofReference("  $uuid \n"))
        assertEquals("proof_ABC-1.2", parseProofReference("proof_ABC-1.2"))
    }

    @Test fun `full public URL strips query and fragment`() {
        assertEquals(uuid, parseProofReference("https://proofs.example.org/api/v1/public/proofs/$uuid?format=pdf#top"))
        assertEquals(uuid, parseProofReference("http://example.com/public/proofs/$uuid"))
    }

    @Test fun `proofs path trailing slash and proof singular path parse`() {
        assertEquals("proof-123", parseProofReference("https://example.com/proofs/proof-123/"))
        assertEquals("proof-123", parseProofReference("/proofs/proof-123?x=1"))
        assertEquals("abc_456", parseProofReference("https://web.example.com/proof/abc_456"))
        assertEquals("abc_456", parseProofReference("/proof/abc_456/"))
        assertEquals("abc_456", parseProofReference("https://web.example.com/proof/abc_456/#claim"))
    }

    @Test fun `JSON QR payloads extract proofId or id`() {
        assertEquals(uuid, parseProofReference("""{"proofId":"$uuid","url":"https://example.com/proof/$uuid"}"""))
        assertEquals("p-2", parseProofReference("""{"proof_id":"p-2"}"""))
        assertEquals("id-3", parseProofReference("""{"id":"id-3"}"""))
        assertEquals("nested-9", parseProofReference("""{"proofId":"https://host.example/proofs/nested-9/"}"""))
        assertEquals("fallback-7", parseProofReference("""{"proofId":"","id":"fallback-7"}"""))
    }

    @Test fun `malformed and injection inputs return null`() {
        val invalid = listOf(
            null,
            "",
            "   ",
            "not a uuid with spaces",
            "javascript:alert(1)",
            "javascript:alert(1)//proofs/abc",
            "data:text/plain,proofs/abc",
            "ftp://example.com/proofs/abc",
            "../proofs/../secret",
            "/proofs/..",
            "/proofs/.",
            "/proofs/abc/extra",
            "/other/abc",
            "/proofs/a%2Fb",
            "<script>alert(1)</script>",
            "{not valid json",
            """{"proofId":123}""",
            """{"foo":"bar"}""",
            "x".repeat(129),
        )
        for (value in invalid) {
            assertNull("Expected null for <$value>", parseProofReference(value))
        }
    }

    @Test fun `proofQrContent prefers public URL and round trips through parseProofReference`() {
        val base = "https://api.example.org"
        val fromServer = proofQrContent(uuid, "https://web.example.org/proof/$uuid", base)
        assertEquals("https://web.example.org/proof/$uuid", fromServer)
        assertEquals(uuid, parseProofReference(fromServer))

        val relative = proofQrContent(uuid, "/proof/$uuid", "$base/api/v1/")
        assertEquals("https://api.example.org/proof/$uuid", relative)
        assertEquals(uuid, parseProofReference(relative))

        val fallback = proofQrContent(uuid, null, "$base/")
        assertEquals("$base/api/v1/public/proofs/$uuid", fallback)
        assertEquals(uuid, parseProofReference(fallback))
    }

    @Test fun `integration modes never paint sandbox or unverified as positive`() {
        for (mode in listOf("sandbox", "unverified", "unavailable", "mock", "pending")) {
            assertNotEquals(HonestTone.POSITIVE, integrationModeTone(mode))
        }
        assertEquals(HonestTone.POSITIVE, integrationModeTone("live"))
        assertEquals(R.string.proof_mode_sandbox, integrationModeText("sandbox").id)
        assertEquals(UiText(R.string.proof_mode_not_reported), integrationModeText(null))
        assertEquals("future mode", integrationModeText("future_mode").literal)
    }

    @Test fun `verification JSON summary renders scalar rows and checks with honest tones`() {
        val element = JsonParser.parseString(
            """
            {
              "overallStatus": "unavailable",
              "verified": true,
              "commitmentMatch": false,
              "chainStatus": "unavailable",
              "checkedAt": "2026-12-29T10:00:00Z",
              "checks": [
                {"key":"schema_signature","label":"Schema and manifest integrity","status":"passed","detail":"Hash matches"},
                {"key":"chain","label":"Ledger anchor","status":"unavailable","detail":"No live node"}
              ]
            }
            """.trimIndent(),
        )
        val fields = verificationScalarRows(element).associateBy { it.label }
        assertEquals(HonestTone.WARNING, fields["Overall status"]?.tone)
        assertEquals(HonestTone.POSITIVE, fields["Verified"]?.tone)
        assertEquals(HonestTone.ERROR, fields["Commitment match"]?.tone)
        assertEquals(HonestTone.WARNING, fields["Chain status"]?.tone)
        assertEquals(HonestTone.NEUTRAL, fields["Checked at"]?.tone)

        val checks = parseVerificationChecks(element)
        assertEquals(2, checks.size)
        assertEquals(uiLiteral("Schema and manifest integrity"), checks[0].label)
        assertEquals("Hash matches", checks[0].detail)
        assertEquals(HonestTone.POSITIVE, verificationStatusTone(checks[0].status))
        assertEquals(HonestTone.WARNING, verificationStatusTone(checks[1].status))
        assertEquals(HonestTone.POSITIVE, verificationStatusTone("valid"))
        assertEquals(HonestTone.ERROR, verificationStatusTone("invalid"))
        assertTrue(verificationScalarRows(null).isEmpty())
        assertTrue(parseVerificationChecks(null).isEmpty())
    }
}
