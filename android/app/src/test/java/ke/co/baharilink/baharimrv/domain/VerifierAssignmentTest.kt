package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerifierAssignmentTest {
    private val uuid = "3fa85f64-5717-4562-b3fc-2c963f66afa6"

    @Test fun `uuid shape is accepted and padded`() {
        assertTrue(isUuidShape(uuid))
        assertTrue(isUuidShape(" $uuid "))
        assertTrue(isUuidShape(uuid.uppercase()))
    }

    @Test fun `anything the database would reject is caught on the handset`() {
        // A non-UUID verifier id reaches Postgres as a query parameter and surfaces as a bare 500,
        // which tells a field worker nothing. Shape-checking turns it into a field message.
        for (bad in listOf("", "   ", "verifier-1", "0xabc", uuid.dropLast(1), uuid + "0", uuid.replace("-", ""))) {
            assertFalse("$bad should not look like a uuid", isUuidShape(bad))
        }
        assertFalse(isUuidShape("gggggggg-5717-4562-b3fc-2c963f66afa6"))
        // UUID.fromString is looser than the pattern: these parse but must not be sent.
        assertFalse(isUuidShape("1-2-3-4-5"))
        assertFalse(isUuidShape("urn:uuid:3fa85f64-5717-4562-b3fc-2c963f66afa6"))
    }

    @Test fun `errors are keyed by field so the sheet marks the right row`() {
        val both = validateVerifierAssignment("", "")
        assertEquals(UiText(R.string.repo_err_activity_id_required), both["activityId"])
        assertEquals(UiText(R.string.assign_err_verifier_required), both["verifierId"])
        assertEquals(2, both.size)

        val onlyActivity = validateVerifierAssignment("", "not-a-uuid")
        assertTrue(onlyActivity.containsKey("activityId"))
        assertEquals(UiText(R.string.assign_err_verifier_uuid), onlyActivity["verifierId"])

        val onlyVerifier = validateVerifierAssignment("activity-1", "verifier-1")
        assertFalse(onlyVerifier.containsKey("activityId"))
        assertEquals(1, onlyVerifier.size)

        assertTrue(validateVerifierAssignment("activity-1", uuid).isEmpty())
    }

    @Test fun `assignment opens a request and does not verify anything`() {
        assertEquals(R.string.assign_note_effect, verificationEffectNoteRes())
    }

    @Test fun `a verifier who already took the work is named as such`() {
        assertEquals(R.string.assign_existing_open, verificationRequestStateNoteRes("in_review"))
        assertEquals(R.string.assign_existing_open, verificationRequestStateNoteRes(" IN_REVIEW "))
        assertEquals(R.string.assign_done, verificationRequestStateNoteRes("requested"))
        assertEquals(R.string.assign_done, verificationRequestStateNoteRes(""))
        // The server's vocabulary is snake_case — `internal/verification/service.go:655` writes the
        // literal "in_review". A space here is not a casing variant of that word, so it is reported
        // as a fresh request rather than silently matched: an unknown status is a stranger, not a
        // synonym.
        assertEquals(R.string.assign_done, verificationRequestStateNoteRes("in review"))
    }
}
