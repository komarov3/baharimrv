package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.data.local.EvidenceEntity
import ke.co.baharilink.baharimrv.data.local.EvidenceKind
import ke.co.baharilink.baharimrv.data.local.MonitoringRecordEntity
import ke.co.baharilink.baharimrv.data.local.MonitoringWithEvidence
import ke.co.baharilink.baharimrv.data.local.SyncState
import ke.co.baharilink.baharimrv.ui.components.CopyFailure
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMappingTest {
    private fun record(
        clientId: String = "11111111-1111-4111-8111-111111111111",
        averageHeightMeters: Double = 1.5,
    ) = MonitoringRecordEntity(
        clientId = clientId,
        userId = "monitor-1",
        projectId = "project-1",
        plotId = "plot-1",
        activityId = "activity-1",
        latitude = -6.7924,
        longitude = 39.2083,
        gpsAccuracyMeters = 4.0,
        plantedCount = 40,
        aliveCount = 36,
        averageHeightMeters = averageHeightMeters,
        species = "Rhizophora mucronata",
        deviceCapturedAtEpochMs = 1_730_000_000_123L,
        methodologyVersion = "VM001 v1.2",
        schemaVersion = 1,
        contentCommitment = "not-used-in-mapping",
        createdAtEpochMs = 1_730_000_000_000L,
        updatedAtEpochMs = 1_730_000_000_000L,
    )

    private fun evidence(clientId: String, sha256: String, name: String) = EvidenceEntity(
        clientId = clientId,
        userId = "monitor-1",
        recordClientId = "11111111-1111-4111-8111-111111111111",
        kind = EvidenceKind.PHOTO,
        localUri = "file:///evidence/$clientId",
        originalFileName = name,
        mimeType = "image/jpeg",
        sizeBytes = 1024L,
        sha256 = sha256,
        capturedAtEpochMs = 1_730_000_000_000L,
    )

    @Test
    fun quantitiesAreCanonicalisedAtSixDecimalsWithoutExponents() {
        assertEquals("1.500000", quantity(1.5))
        assertEquals("0.000000", quantity(0.0))
        assertEquals("123456789.123457", quantity(1.2345678912345678E8))
    }

    @Test
    fun deviceTimestampIsUtcWithMilliseconds() {
        assertEquals("2024-10-27T03:33:20.123Z", deviceTimestamp(1_730_000_000_123L))
    }

    @Test
    fun syncRecordCarriesUnsignedAttestationAndNestedLocation() {
        val syncRecord = MonitoringWithEvidence(record(), emptyList()).toSyncRecord()
        assertEquals("activity-1", syncRecord.activityId)
        assertEquals("1", syncRecord.schemaVersion)
        assertEquals("1.500000", syncRecord.averageHeightMetres)
        assertEquals(4.0, syncRecord.location.accuracyMetres, 0.0)
        assertEquals(ATTESTATION_STATEMENT, syncRecord.attestation.statement)
        assertNull(syncRecord.attestation.identityDid)
        assertNull(syncRecord.attestation.signature)
    }

    @Test
    fun theAttestationSentIsTheRecordsOwnSentenceNotTheBuildsDefault() {
        val swahili = "Niliandika uchunguzi huu kwenye kigawo na ninathibitisha kuwa unaeleza nilichopima."
        val affirmed = record().copy(attestedStatement = swahili, attestedAtEpochMs = 1_730_000_000_456L)
        assertEquals(swahili, MonitoringWithEvidence(affirmed, emptyList()).toSyncRecord().attestation.statement)
        // A row this build never wrote — schema 4 or earlier — keeps sending the bytes the server
        // hashed, because any other sentence would come back a conflict on retry.
        assertEquals(ATTESTATION_STATEMENT, record().attestedStatement)
        // The sentence is inside the commitment, so a record cannot be re-labelled after the fact:
        // changing what was affirmed changes the fingerprint a reviewer checks.
        assertNotEquals(
            CanonicalMonitoring.commitment(affirmed, emptyList()),
            CanonicalMonitoring.commitment(affirmed.copy(attestedStatement = ATTESTATION_STATEMENT), emptyList()),
        )
        assertEquals(
            CanonicalMonitoring.commitment(affirmed, emptyList()),
            CanonicalMonitoring.commitment(affirmed.copy(attestedAtEpochMs = 999L), emptyList()),
        )
    }

    @Test
    fun manifestIsOrderedByHashThenName() {
        val later = evidence("b", "bbb", "second.jpg")
        val earlier = evidence("a", "aaa", "first.jpg")
        val sameHashOtherName = evidence("c", "aaa", "aardvark.jpg")
        val manifest = MonitoringWithEvidence(record(), listOf(later, sameHashOtherName, earlier))
            .toSyncRecord()
            .evidenceManifest
        assertEquals(listOf("aardvark.jpg", "first.jpg", "second.jpg"), manifest.map { it.name })
        assertEquals(listOf("photo", "photo", "photo"), manifest.map { it.kind })
    }

    @Test
    fun batchUsesTheServerActionTypeAndSortsByClientId() {
        val first = record(clientId = "aaa")
        val second = record(clientId = "bbb")
        val batch = SyncPayloadFactory.create(
            listOf(MonitoringWithEvidence(second, emptyList()), MonitoringWithEvidence(first, emptyList())),
        )
        assertEquals(2, batch.actions.size)
        assertEquals("monitoring_record", batch.actions.first().type)
        assertEquals(listOf("aaa", "bbb"), batch.actions.map { it.record.clientId })
    }

    @Test
    fun batchRejectsEmptyAndOversizedPayloads() {
        assertEquals(
            UiText(R.string.sync_err_batch_empty),
            guardCopy { SyncPayloadFactory.create(emptyList()) },
        )
        val tooMany = (1..51).map { MonitoringWithEvidence(record(clientId = "id-%02d".format(it)), emptyList()) }
        assertEquals(
            UiText(R.string.sync_err_batch_max, listOf(SyncPayloadFactory.MAX_BATCH)),
            guardCopy { SyncPayloadFactory.create(tooMany) },
        )
    }

    @Test
    fun serverStatusesMapToDeviceStates() {
        assertEquals(SyncState.SUBMITTED, syncStateFromServer("submitted"))
        assertEquals(SyncState.SYNC_CONFLICT, syncStateFromServer("sync_conflict"))
        assertEquals(SyncState.SYNC_FAILED, syncStateFromServer("failed"))
        assertNull(syncStateFromServer("something_new"))
    }

    @Test
    fun commitmentIsStableAcrossEvidenceOrderAndSensitiveToMeasurements() {
        val items = listOf(evidence("a", "aaa", "first.jpg"), evidence("b", "bbb", "second.jpg"))
        val reversed = listOf(items[1], items[0])
        val base = CanonicalMonitoring.commitment(record(), items)
        assertEquals(base, CanonicalMonitoring.commitment(record(), reversed))
        assertTrue(base != CanonicalMonitoring.commitment(record(averageHeightMeters = 1.6), items))
    }

    @Test
    fun syncRecordCarriesObservationsCoordinateSourceAndIdentitySignature() {
        val base = record().copy(
            observations = "90% survival along western boundary; replanted 4 gaps",
            coordinateSource = "manual",
            identityDid = "did:jaha:monitor-1",
            attestationSignature = "c2lnbmF0dXJl",
        )
        val payload = MonitoringWithEvidence(base, emptyList()).toSyncRecord()
        assertEquals(base.observations, payload.observations)
        assertEquals("manual", payload.location.source)
        assertEquals("did:jaha:monitor-1", payload.attestation.identityDid)
        assertEquals("c2lnbmF0dXJl", payload.attestation.signature)
        assertEquals(50, SyncPayloadFactory.MAX_BATCH)
    }

    @Test
    fun commitmentCoversObservationsAndDefaultsLegacySourceToUnrecorded() {
        val base = record()
        val withNotes = base.copy(observations = "Heavy siltation at plot edge")
        assertTrue(CanonicalMonitoring.commitment(base, emptyList()) != CanonicalMonitoring.commitment(withNotes, emptyList()))
        assertEquals("unrecorded", MonitoringWithEvidence(base, emptyList()).toSyncRecord().location.source)
        assertEquals("network", MonitoringWithEvidence(base.copy(coordinateSource = "network"), emptyList()).toSyncRecord().location.source)
    }

    @Test
    fun syncRecordCarriesTheMockClaimAndTheCommitmentIgnoresIt() {
        val honest = record().copy(coordinateSource = "gps")
        val spoofed = honest.copy(locationMocked = true)
        assertTrue(MonitoringWithEvidence(spoofed, emptyList()).toSyncRecord().location.mocked)
        assertTrue(!MonitoringWithEvidence(honest, emptyList()).toSyncRecord().location.mocked)
        // The source stays what the device said it used. Provenance and honesty are separate facts
        // and collapsing them would lose one.
        assertEquals("gps", MonitoringWithEvidence(spoofed, emptyList()).toSyncRecord().location.source)

        // Same reason the server gives for leaving it out of contentCommitment: a field added to
        // the fingerprint changes every record captured before the claim existed.
        assertEquals(
            CanonicalMonitoring.commitment(honest, emptyList()),
            CanonicalMonitoring.commitment(spoofed, emptyList()),
        )
    }

    private fun guardCopy(block: () -> Unit): UiText? =
        try {
            block()
            null
        } catch (error: Throwable) {
            (error as? CopyFailure)?.text
        }
}
