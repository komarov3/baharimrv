package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.AnchorStatusDto
import ke.co.baharilink.baharimrv.data.remote.ProvenanceEventDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Anchors the Honest State Rule on the one surface where a wrong word becomes a claim a buyer can
 * act on: the device must never turn its own bookkeeping into a statement about a ledger.
 */
class AnchorStateTest {
    private fun status(
        readback: String?,
        rowStatus: String = "anchored",
        explorerUrl: String? = "https://explorer.testnet.iota.cafe/object/0xabc",
        objectId: String? = "0xabc",
        revocation: String? = null,
        canRetry: Boolean = false,
    ) = AnchorStatusDto(
        eventId = "event-1",
        activityId = "activity-1",
        status = rowStatus,
        readback = readback,
        explorerUrl = explorerUrl,
        objectId = objectId,
        revocation = revocation,
        canRetry = canRetry,
    )

    @Test fun `readback vocabulary maps to the server's own verdict`() {
        assertEquals(AnchorVerdict.CONFIRMED, anchorVerdict(status("confirmed")))
        assertEquals(AnchorVerdict.NOT_ANCHORED, anchorVerdict(status("not_anchored")))
        assertEquals(AnchorVerdict.FAILED, anchorVerdict(status("failed")))
        assertEquals(AnchorVerdict.SANDBOX_ONLY, anchorVerdict(status("unavailable_in_sandbox")))
    }

    @Test fun `an anchored row with no readback is never reported as confirmed`() {
        // The regression this guards: `status == "anchored"` is a platform row state. Reading it as a
        // chain confirmation is exactly the overclaim the app is not allowed to make.
        assertEquals(AnchorVerdict.UNVERIFIED, anchorVerdict(status(readback = null)))
        assertEquals(AnchorVerdict.UNVERIFIED, anchorVerdict(status("")))
        assertEquals(AnchorVerdict.UNVERIFIED, anchorVerdict(status("   ")))
    }

    @Test fun `a readback word this build does not know stays unverified`() {
        assertEquals(AnchorVerdict.UNVERIFIED, anchorVerdict(status("CONFIRMD")))
        assertEquals(AnchorVerdict.UNVERIFIED, anchorVerdict(status("confirmed_by_peer")))
        // Casing and padding are tolerated; an unknown word is not upgraded.
        assertEquals(AnchorVerdict.CONFIRMED, anchorVerdict(status("  Confirmed ")))
    }

    @Test fun `only an unfinished row may be called pending`() {
        assertEquals(AnchorVerdict.PENDING, anchorVerdict(status(readback = null, rowStatus = "pending")))
        assertEquals(AnchorVerdict.PENDING, anchorVerdict(status(readback = null, rowStatus = "PENDING")))
        assertEquals(AnchorVerdict.UNVERIFIED, anchorVerdict(status(readback = null, rowStatus = "anchored")))
    }

    @Test fun `explorer link requires a confirmed readback not just an object id`() {
        val confirmed = status("confirmed")
        assertTrue(anchorExplorerUsable(confirmed))
        assertFalse(anchorExplorerUsable(status("confirmed", explorerUrl = "  ")))
        assertFalse(anchorExplorerUsable(status("confirmed", objectId = null)))
        // The point: a row that carries an object id but no readback gets no link.
        assertFalse(anchorExplorerUsable(status(readback = null)))
        assertFalse(anchorExplorerUsable(status("not_anchored")))
    }

    @Test fun `canRetry is the server's flag and nothing else`() {
        assertTrue(anchorRetryOffered(status("failed", canRetry = true)))
        assertFalse(anchorRetryOffered(status("failed", canRetry = false)))
        assertFalse(anchorRetryOffered(status("confirmed", canRetry = false)))
        // Pass-through on purpose. `backend/internal/provenance/service.go:448` sets
        // canRetry = status is pending or failed, so the handset re-deriving that rule would only
        // create a second place for it to drift. A server that ever sends true on an anchored row is
        // a server bug to fix once, not something this layer should paper over.
        assertTrue(anchorRetryOffered(status("confirmed", canRetry = true)))
    }

    @Test fun `readout blanks empty strings and drops the none revocation marker`() {
        val readout = AnchorStatusDto(
            eventId = "event-1",
            activityId = "activity-1",
            status = " anchored ",
            readback = "confirmed",
            lastError = "",
            confirmedAt = "",
            objectId = " ",
            commitment = "",
            explorerUrl = "",
            revocation = "NONE",
            network = "testnet",
        ).toReadout()

        assertEquals(AnchorVerdict.CONFIRMED, readout.verdict)
        assertEquals("anchored", readout.rowStatus)
        assertNull(readout.lastError)
        assertNull(readout.confirmedAt)
        assertNull(readout.objectId)
        assertNull(readout.commitment)
        assertNull(readout.explorerUrl)
        assertNull(readout.revocation)
        assertFalse(readout.offerExplorer)
        assertEquals("testnet", readout.network)
    }

    @Test fun `a revocation that never reached the ledger is named`() {
        assertEquals(R.string.anchor_revocation_published, anchorRevocationLabelRes("published"))
        assertEquals(R.string.anchor_revocation_unpublished, anchorRevocationLabelRes(" Unpublished "))
        assertNull(anchorRevocationLabelRes("none"))
        assertNull(anchorRevocationLabelRes(null))
        assertNull(anchorRevocationLabelRes("bogus"))
    }

    @Test fun `every verdict has its own label and note`() {
        val verdicts = AnchorVerdict.entries
        val labels = verdicts.map(::anchorVerdictLabelRes)
        val notes = verdicts.map(::anchorVerdictNoteRes)
        assertEquals(verdicts.size, labels.distinct().size)
        assertEquals(verdicts.size, notes.distinct().size)
        assertTrue(labels.all { it != 0 })
        assertTrue(notes.all { it != 0 })
        // A sandbox reading must not share a line with a confirmed one.
        assertNotEqualsRes(anchorVerdictNoteRes(AnchorVerdict.SANDBOX_ONLY), anchorVerdictNoteRes(AnchorVerdict.CONFIRMED))
        assertNotEqualsRes(anchorVerdictLabelRes(AnchorVerdict.UNVERIFIED), anchorVerdictLabelRes(AnchorVerdict.CONFIRMED))
    }

    private fun assertNotEqualsRes(left: Int, right: Int) = assertTrue("res ids must differ", left != right)

    private fun event(id: String, type: String, version: Int, timestamp: String = "2026-03-01T00:00:00Z") =
        ProvenanceEventDto(
            id = id,
            type = type,
            actor = "manager-1",
            timestamp = timestamp,
            status = "anchored",
            version = version,
        )

    @Test fun `an activity with no achievement claim has no anchor event`() {
        assertNull(anchorEventId(emptyList()))
        // Falling back to the newest event of any type is refused on purpose: an evidence row is
        // anchored too, and its status would be shown under a heading that says achievement claim.
        assertNull(anchorEventId(listOf(event("ev-1", "evidence_submitted", 4), event("ev-2", "retired", 5))))
        assertNull(anchorEventId(listOf(event("ev-1", "planted", 1))))
    }

    @Test fun `the highest claim version wins regardless of list order`() {
        val events = listOf(
            event("ev-v5", "achieved_unverified", 5),
            event("ev-v2", "achieved_unverified", 2),
        )
        assertEquals("ev-v5", anchorEventId(events))
        assertEquals("ev-v5", anchorEventId(events.reversed()))
    }

    @Test fun `timestamp breaks a tie between two rows claiming the same version`() {
        val older = event("ev-old", "achievement_verified", 3, "2026-01-01T08:15:00+03:00")
        val newer = event("ev-new", "achievement_verified", 3, "2026-02-01T08:15:00+03:00")
        assertEquals("ev-new", anchorEventId(listOf(newer, older)))
        assertEquals("ev-new", anchorEventId(listOf(older, newer)))
    }

    @Test fun `an unparseable timestamp never loses to a readable one but does not crash`() {
        val junk = event("ev-junk", "achieved_unverified", 3, "not-a-date")
        val blank = event("ev-blank", "achieved_unverified", 3, "  ")
        val good = event("ev-good", "achieved_unverified", 3, "2026-05-05T00:00:00Z")
        assertEquals("ev-good", anchorEventId(listOf(junk, blank, good)))
        // Two rows with no usable time at all: deterministic, first in list order wins.
        assertEquals("ev-junk", anchorEventId(listOf(junk, blank)))
        assertEquals("ev-blank", anchorEventId(listOf(blank, junk)))
    }

    @Test fun `a claim type is matched exactly, not by prefix`() {
        assertNull(anchorEventId(listOf(event("ev-1", "achieved", 1))))
        assertNull(anchorEventId(listOf(event("ev-1", "achievement_verified_v2", 1))))
        assertEquals("ev-1", anchorEventId(listOf(event("ev-1", "achievement_verified", 1))))
    }
}
