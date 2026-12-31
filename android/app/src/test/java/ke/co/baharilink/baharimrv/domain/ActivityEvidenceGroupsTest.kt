package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.data.remote.ActivityEvidenceDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityEvidenceGroupsTest {
    private fun serverRow(id: String, sha: String) = ActivityEvidenceDto(
        id = id,
        activityId = "activity-1",
        kind = "photo",
        sha256 = sha,
        mediaType = "image/jpeg",
        sizeBytes = 1024L,
        createdAt = "2026-04-01T10:00:00Z",
    )

    private fun queueRow(clientId: String, sha: String) = QueuedEvidenceRow(
        evidenceClientId = clientId,
        recordClientId = "record-1",
        kind = "photo",
        mimeType = "image/jpeg",
        sha256 = sha,
        sizeBytes = 1024L,
        capturedAtEpochMs = 1_700_000_000_000L,
        uploadState = "queued",
    )

    @Test fun `server and device counts stay separate`() {
        val groups = groupActivityEvidence(
            server = listOf(serverRow("s1", "aaa"), serverRow("s2", "bbb")),
            queued = listOf(queueRow("q1", "ccc")),
        )
        assertEquals(2, groups.serverCount)
        assertEquals(1, groups.queuedCount)
        assertEquals(1, groups.notYetUploadedCount)
    }

    @Test fun `a queue row the server already holds is not counted as unpublished`() {
        val groups = groupActivityEvidence(
            server = listOf(serverRow("s1", "AAA")),
            queued = listOf(queueRow("q1", "aaa"), queueRow("q2", "zzz")),
        )
        assertEquals(1, groups.notYetUploadedCount)
        assertEquals(2, groups.queuedCount)
    }

    @Test fun `hashes are matched trimmed and case-folded`() {
        val groups = groupActivityEvidence(
            server = listOf(serverRow("s1", "  AbC123 ")),
            queued = listOf(queueRow("q1", "abc123")),
        )
        assertTrue(groups.serverHashes.contains("abc123"))
        assertEquals(0, groups.notYetUploadedCount)
        assertTrue(queueRow("q1", "ABC123").isAlreadyOnServer(groups.serverHashes))
    }

    @Test fun `a blank hash never links the two lists`() {
        // A blank server sha256 is an unfinished manifest, not a value to match on; folding every
        // blank local row onto it would hide evidence that was never uploaded.
        val groups = groupActivityEvidence(
            server = listOf(serverRow("s1", ""), serverRow("s2", "   ")),
            queued = listOf(queueRow("q1", ""), queueRow("q2", "  ")),
        )
        assertTrue(groups.serverHashes.isEmpty())
        assertEquals(2, groups.notYetUploadedCount)
        assertFalse(queueRow("q1", "").isAlreadyOnServer(setOf("")))
    }

    @Test fun `no rows at all is empty rather than an error`() {
        val groups = groupActivityEvidence(emptyList(), emptyList())
        assertEquals(0, groups.serverCount)
        assertEquals(0, groups.queuedCount)
        assertEquals(0, groups.notYetUploadedCount)
    }
}
