package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.data.local.EvidenceEntity
import ke.co.baharilink.baharimrv.data.local.EvidenceKind
import ke.co.baharilink.baharimrv.data.local.EvidenceUploadState
import ke.co.baharilink.baharimrv.data.local.MonitoringRecordEntity
import ke.co.baharilink.baharimrv.data.local.SyncState
import ke.co.baharilink.baharimrv.data.remote.MonitoringRecordViewDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitoringSyncHistoryAndCopyTest {
    private fun record(clientId: String, state: SyncState) = MonitoringRecordEntity(
        clientId = clientId,
        userId = "monitor-1",
        serverId = if (state == SyncState.SYNC_CONFLICT) null else "srv-$clientId",
        projectId = "p1",
        plotId = "plot-1",
        activityId = "act-1",
        latitude = -6.79,
        longitude = 39.20,
        gpsAccuracyMeters = 5.0,
        plantedCount = 100,
        aliveCount = 92,
        averageHeightMeters = 1.2,
        species = "Avicennia marina",
        deviceCapturedAtEpochMs = 1_730_000_000_000L,
        methodologyVersion = "1.0",
        schemaVersion = 1,
        syncState = state,
        contentCommitment = "old-commitment",
        createdAtEpochMs = 1_730_000_000_000L,
        updatedAtEpochMs = 1_730_000_000_000L,
        observations = "original field notes",
        coordinateSource = "gps",
        identityDid = "did:old",
        attestationSignature = "old-signature",
        lastError = "conflict detail",
    )

    private fun evidence(id: String, recordId: String) = EvidenceEntity(
        clientId = id,
        userId = "monitor-1",
        recordClientId = recordId,
        kind = EvidenceKind.PHOTO,
        localUri = "file:///old/$id",
        originalFileName = "$id.jpg",
        mimeType = "image/jpeg",
        sizeBytes = 100L,
        sha256 = "sha-$id",
        capturedAtEpochMs = 1_730_000_000_000L,
        uploadState = EvidenceUploadState.FAILED,
        lastError = "HTTP 500",
    )

    @Test
    fun draftCopyGetsFreshIdsClearsSignatureAndRemapsEvidence() {
        val original = record("old-record", SyncState.SYNC_CONFLICT)
        val oldEvidence = listOf(evidence("ev-old", "old-record"))
        val (draft, copiedEvidence) = buildDraftCopy(
            original = original,
            oldEvidence = oldEvidence,
            newRecordClientId = "new-record",
            files = listOf(
                DraftCopyEvidenceFile(
                    sourceEvidenceId = "ev-old",
                    newEvidenceId = "ev-new",
                    localUri = "file:///new/ev-new",
                    sizeBytes = 100L,
                    sha256 = "sha-ev-old",
                ),
            ),
            nowEpochMs = 1_800_000_000_000L,
        )

        assertEquals("new-record", draft.clientId)
        assertNull(draft.serverId)
        assertNull(draft.serverReceiptAtEpochMs)
        assertEquals(SyncState.ON_DEVICE, draft.syncState)
        assertNull(draft.attestationSignature)
        assertNull(draft.identityDid)
        assertNull(draft.lastError)
        assertEquals(0, draft.syncAttempts)
        assertEquals("original field notes", draft.observations)
        assertEquals("gps", draft.coordinateSource)
        assertNotEquals("old-commitment", draft.contentCommitment)
        assertEquals(CanonicalMonitoring.commitment(draft.copy(contentCommitment = ""), copiedEvidence), draft.contentCommitment)

        assertEquals(1, copiedEvidence.size)
        val ev = copiedEvidence.single()
        assertEquals("ev-new", ev.clientId)
        assertEquals("new-record", ev.recordClientId)
        assertEquals("file:///new/ev-new", ev.localUri)
        assertEquals("sha-ev-old", ev.sha256)
        assertNull(ev.serverId)
        assertEquals(EvidenceUploadState.PENDING, ev.uploadState)
        assertNull(ev.lastError)
    }

    @Test
    fun discardAndCopyRulesProtectSubmittedRecords() {
        assertTrue(canCopyAsNewDraft(SyncState.SYNC_CONFLICT))
        assertTrue(canCopyAsNewDraft(SyncState.SYNC_FAILED))
        assertTrue(!canCopyAsNewDraft(SyncState.ON_DEVICE))
        assertTrue(!canCopyAsNewDraft(SyncState.SUBMITTED))

        assertTrue(canDiscardLocalDraft(SyncState.ON_DEVICE))
        assertTrue(canDiscardLocalDraft(SyncState.SYNC_FAILED))
        assertTrue(canDiscardLocalDraft(SyncState.SYNC_CONFLICT))
        assertTrue(!canDiscardLocalDraft(SyncState.SUBMITTED))
        assertTrue(!canDiscardLocalDraft(SyncState.ANCHORED))
        assertTrue(!canDiscardLocalDraft(SyncState.UPLOADING))
    }

    private fun remote(
        id: String?,
        clientId: String?,
        monitorId: String? = "user-1",
        status: String = "submitted",
        signed: Boolean = true,
    ) = MonitoringRecordViewDto(
        id = id,
        clientId = clientId,
        monitorId = monitorId,
        syncStatus = status,
        signed = signed,
        aliveCount = 80,
        plantedCount = 100,
        averageHeightMetres = "1.450000",
        species = "Rhizophora mucronata",
        latitude = -6.8,
        longitude = 39.3,
        gpsAccuracyMeters = 6.5,
        methodologyVersion = "2.0",
        deviceTimestamp = "2024-11-14T22:13:20Z",
        serverReceiptTime = "2024-11-14T22:14:00Z",
        observations = "server note",
        coordinateSource = "network",
        contentCommitment = "server-commitment",
    )

    @Test
    fun mockClaimSurvivesHistoryMergeAndADraftCopy() {
        val plan = mergeServerHistoryRows(
            existing = emptyList(),
            remote = listOf(
                remote("srv-mock", "mock-cid").copy(locationMocked = true),
                remote("srv-plain", "plain-cid"),
            ),
            currentUserId = "user-1",
            projectId = "p1",
            activityId = "act-1",
            nowEpochMs = 5_000L,
        )
        assertEquals(2, plan.inserts.size)
        val byServerId = plan.inserts.associateBy { it.serverId }
        assertTrue(byServerId.getValue("srv-mock").locationMocked)
        // A server row that never claimed anything reads back unclaimed, not suspect: the key is
        // absent for every record stored before the field existed.
        assertTrue(!byServerId.getValue("srv-plain").locationMocked)

        // Re-recording a spoofed capture as a new draft keeps the claim. Same phone, same fix, and
        // dropping it would launder the record into an ordinary GPS capture.
        val (draft, _) = buildDraftCopy(
            original = record("mock-old", SyncState.SYNC_CONFLICT).copy(locationMocked = true),
            oldEvidence = emptyList(),
            newRecordClientId = "mock-new",
            files = emptyList(),
            nowEpochMs = 1_800_000_000_000L,
        )
        assertTrue(draft.locationMocked)
        assertEquals("mock-new", draft.clientId)
        // The copy inherits the affirmation the monitor actually gave (data class copy, not a fresh
        // default): re-recording the same testimony under a new id must not invent new words.
        assertEquals(ATTESTATION_STATEMENT, draft.attestedStatement)
    }

    @Test
    fun anInboundRowAdoptsTheStatementTheServerHolds() {
        val swahili = "Niliandika uchunguzi huu kwenye kigawo na ninathibitisha kuwa unaeleza nilichopima."
        val plan = mergeServerHistoryRows(
            existing = emptyList(),
            remote = listOf(
                remote("srv-sw", "sw-cid").copy(attestationStatement = swahili),
                remote("srv-nil", "nil-cid"),
                remote("srv-blank", "blank-cid").copy(attestationStatement = "   "),
            ),
            currentUserId = "user-1",
            projectId = "p1",
            activityId = "act-1",
            nowEpochMs = 5_000L,
        )
        val byServerId = plan.inserts.associateBy { it.serverId }
        assertEquals(3, plan.inserts.size)
        // A record is only ever as trustworthy as the sentence a monitor agreed to, so the phone keeps
        // the server's words rather than substituting this build's.
        assertEquals(swahili, byServerId.getValue("srv-sw").attestedStatement)
        // Never blank: the server rejects an empty attestation, so a row whose statement did not reach
        // the phone falls back to the constant instead of becoming unuploadable on the next retry.
        assertEquals(ATTESTATION_STATEMENT, byServerId.getValue("srv-nil").attestedStatement)
        assertEquals(ATTESTATION_STATEMENT, byServerId.getValue("srv-blank").attestedStatement)
    }

    @Test
    fun historyMergeNeverClobbersConflictsAndOnlyInsertsOwnRecords() {
        val conflictLocal = record("shared-cid", SyncState.SYNC_CONFLICT).copy(contentCommitment = "local-conflict")
        val draftLocal = record("draft-cid", SyncState.SUBMITTED).copy(serverId = null, syncState = SyncState.ON_DEVICE)
        val plan = mergeServerHistoryRows(
            existing = listOf(conflictLocal, draftLocal),
            remote = listOf(
                remote("srv-conflict", "shared-cid"),
                remote("srv-draft", "draft-cid"),
                remote("srv-own", "own-cid"),
                remote("srv-other", "other-cid", monitorId = "user-2"),
            ),
            currentUserId = "user-1",
            projectId = "p1",
            activityId = "act-1",
            nowEpochMs = 5_000L,
            plotIdByActivityId = mapOf("act-1" to "plot-from-map"),
        )

        // Conflict untouched, draft gets its serverId linked, own unseen row inserted, other user's row skipped.
        assertEquals(1, plan.updates.size)
        val linked = plan.updates.single()
        assertEquals("draft-cid", linked.clientId)
        assertEquals("srv-draft", linked.serverId)
        assertTrue(linked.syncState == SyncState.SUBMITTED)
        assertEquals("IDENTITY_SIGNATURE_VERIFIED", linked.attestationStatus)
        assertEquals(1, plan.inserts.size)
        val inserted = plan.inserts.single()
        assertEquals("srv-own", inserted.serverId)
        assertEquals("plot-from-map", inserted.plotId)
        assertEquals("server note", inserted.observations)
        assertEquals("network", inserted.coordinateSource)
        assertTrue(plan.updates.none { it.clientId == "shared-cid" })

        // When currentUserId is null (logged out / unknown), never guess-insert rows.
        val anonymous = mergeServerHistoryRows(
            existing = emptyList(),
            remote = listOf(remote("srv-own", "own-cid")),
            currentUserId = null,
            projectId = "p1",
            activityId = "act-1",
            nowEpochMs = 5_000L,
        )
        assertTrue(anonymous.inserts.isEmpty())
    }
}
