package ke.co.baharilink.baharimrv.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.gson.Gson
import java.util.concurrent.TimeUnit
import ke.co.baharilink.baharimrv.data.local.BahariMrvDatabase
import ke.co.baharilink.baharimrv.data.local.MonitoringRecordEntity
import ke.co.baharilink.baharimrv.data.local.MonitoringWithEvidence
import ke.co.baharilink.baharimrv.data.local.PendingAuthorization
import ke.co.baharilink.baharimrv.data.local.SessionMetadata
import ke.co.baharilink.baharimrv.data.local.SessionMetadataSource
import ke.co.baharilink.baharimrv.data.local.SessionOwner
import ke.co.baharilink.baharimrv.data.local.SessionSecrets
import ke.co.baharilink.baharimrv.data.local.TokenSet
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.data.remote.MonitoringRecordViewDto
import ke.co.baharilink.baharimrv.domain.CanonicalMonitoring
import ke.co.baharilink.baharimrv.domain.SyncPayloadFactory
import ke.co.baharilink.baharimrv.domain.toSyncRecord
import ke.co.baharilink.baharimrv.sync.SyncScheduler
import ke.co.baharilink.baharimrv.ui.components.CopyFailure
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/**
 * The queue half of the mock-location chain: a capture saved with the device's claim has to keep it in
 * Room, put it in the batch the phone uploads, and use the field names the backend parses.
 *
 * Nothing here talks to a server. Retrofit is built against a URL that is never called because saving a
 * capture is a local write; the wire check is on the JSON Gson would produce, which is the part that can
 * silently disagree with the Go struct tags.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MockedLocationCaptureTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val gson = Gson()

    private class Owner(initialId: String?) : SessionOwner, SessionMetadataSource {
        private val state = MutableStateFlow(SessionMetadata(subject = initialId.orEmpty()))
        override val session: Flow<SessionMetadata> get() = state
        override suspend fun save(session: SessionMetadata) { state.value = session }
        override suspend fun clear() { state.value = SessionMetadata() }
        override suspend fun currentOwnerId(): String? = state.value.subject.takeIf { it.isNotBlank() }
    }

    private class Secrets : SessionSecrets {
        override fun accessToken(): String? = "access"
        override fun refreshToken(): String? = null
        override fun saveTokens(tokens: TokenSet) = Unit
        override fun pendingAuthorization(): PendingAuthorization? = null
        override fun savePendingAuthorization(pending: PendingAuthorization) = Unit
        override fun clearPendingAuthorization() = Unit
        override fun clearTokens() = Unit
    }

    private val api: BahariMrvApi by lazy {
        Retrofit.Builder()
            .baseUrl("http://127.0.0.1:1/")
            .client(OkHttpClient.Builder().readTimeout(1, TimeUnit.SECONDS).build())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(BahariMrvApi::class.java)
    }

    private fun input(mocked: Boolean, acknowledged: Boolean = true) = CaptureInput(
        projectId = "p1",
        plotId = "plot-1",
        activityId = "act-1",
        latitude = -4.0,
        longitude = 39.001,
        gpsAccuracyMeters = 12.0,
        plantedCount = 50,
        aliveCount = 46,
        averageHeightMeters = 1.2,
        species = "Rhizophora mucronata",
        methodologyVersion = "VM0003 v3.0",
        attested = true,
        observations = "",
        coordinateSource = "gps",
        locationMocked = mocked,
        // The chain under test is what a confirmed capture does with the claim, so the confirmation is
        // granted here; a refusal is its own test below.
        coordinateAcknowledged = acknowledged,
    )

    @Test
    fun savedCaptureKeepsTheClaimAndTheBatchUsesTheFieldNamesTheBackendParses() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        val owner = Owner("monitor-a")
        try {
            val repository = MonitoringRepository(
                context, db, db.monitoringDao(), db.evidenceDao(), api, SyncScheduler(null), owner,
                AuthRepository(api, Secrets(), owner),
            )
            val spoofedId = repository.saveCapture(input(mocked = true), emptyList())
            val quietId = repository.saveCapture(input(mocked = false), emptyList())

            val spoofed = db.monitoringDao().getRecord(spoofedId, "monitor-a")
            val quiet = db.monitoringDao().getRecord(quietId, "monitor-a")
            assertNotNull(spoofed)
            assertNotNull(quiet)
            requireNotNull(spoofed)
            requireNotNull(quiet)
            assertTrue(spoofed.locationMocked)
            // Not-null with a false default, never null: "the device said no" has to stay separable
            // from "this build never asked", which is what the server's view exposes.
            assertTrue(!quiet.locationMocked)
            // Provenance is untouched by the claim — the device did report GPS, and it did report it
            // was injected. Those go out as two fields.
            assertEquals("gps", spoofed.coordinateSource)

            val payload = MonitoringWithEvidence(spoofed, emptyList()).toSyncRecord()
            assertTrue(payload.location.mocked)
            assertEquals("gps", payload.location.source)

            val batchJson = gson.toJson(SyncPayloadFactory.create(listOf(MonitoringWithEvidence(spoofed, emptyList()))))
            // Gson names fields after the Kotlin declarations, and mrv.Location parses exactly these
            // tags. Renaming either side breaks sync silently rather than at compile time.
            assertTrue(batchJson.contains("\"mocked\":true"))
            assertTrue(batchJson.contains("\"source\":\"gps\""))
            assertTrue(batchJson.contains("\"accuracyMetres\""))
            assertTrue(batchJson.contains("\"latitude\":-4.0"))

            // A claim outside the hashed field set cannot change the fingerprint, so a record uploaded
            // before this build keeps the commitment the server already stored for it.
            assertEquals(
                CanonicalMonitoring.commitment(quiet.copy(locationMocked = true), emptyList()),
                CanonicalMonitoring.commitment(quiet, emptyList()),
            )

            // Inbound: the manager's record view carries the flag back to the phone.
            assertTrue(gson.fromJson(
                "{\"coordinateSource\":\"gps\",\"locationMocked\":true}",
                MonitoringRecordViewDto::class.java,
            ).locationMocked)
            assertTrue(!gson.fromJson(
                "{\"coordinateSource\":\"gps\"}",
                MonitoringRecordViewDto::class.java,
            ).locationMocked)
        } finally {
            db.close()
        }
    }

    @Test
    fun aFlaggedCaptureStaysOutOfTheQueueUntilTheMonitorConfirms() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        val owner = Owner("monitor-a")
        try {
            val repository = MonitoringRepository(
                context, db, db.monitoringDao(), db.evidenceDao(), api, SyncScheduler(null), owner,
                AuthRepository(api, Secrets(), owner),
            )
            val spoofedUnconfirmed = runCatching {
                repository.saveCapture(input(mocked = true, acknowledged = false), emptyList())
            }
            assertTrue(spoofedUnconfirmed.exceptionOrNull() is CopyFailure)
            // Refused before the write, not after: a queued record nobody confirmed cannot be undone.
            assertTrue(db.monitoringDao().allRecords("monitor-a").isEmpty())

            // Confirmation clears the gate without erasing the finding it was about.
            val spoofed = repository.saveCapture(input(mocked = true), emptyList())
            assertTrue(requireNotNull(db.monitoringDao().getRecord(spoofed, "monitor-a")).locationMocked)

            // Accuracy past the warning threshold is refused the same way, and inside it nothing extra
            // is asked: 12 m saves with the ordinary attestation tick alone.
            val wide = input(mocked = false).copy(gpsAccuracyMeters = 250.0, coordinateAcknowledged = false)
            assertTrue(runCatching { repository.saveCapture(wide, emptyList()) }.exceptionOrNull() is CopyFailure)
            assertNotNull(repository.saveCapture(wide.copy(coordinateAcknowledged = true), emptyList()))
            assertNotNull(repository.saveCapture(input(mocked = false), emptyList()))
            assertEquals(3, db.monitoringDao().allRecords("monitor-a").size)
        } finally {
            db.close()
        }
    }

    @Test
    fun entityColumnIsPartOfTheRecordIdentityRoomCreates() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        try {
            val base = MonitoringRecordEntity(
                clientId = "plain",
                userId = "monitor-a",
                projectId = "p1",
                plotId = "plot-1",
                activityId = "act-1",
                latitude = -4.0,
                longitude = 39.001,
                gpsAccuracyMeters = 12.0,
                plantedCount = 50,
                aliveCount = 46,
                averageHeightMeters = 1.2,
                species = "Rhizophora mucronata",
                deviceCapturedAtEpochMs = 100L,
                methodologyVersion = "v1",
                schemaVersion = 1,
                contentCommitment = "c",
                createdAtEpochMs = 100L,
                updatedAtEpochMs = 100L,
            )
            assertTrue(!base.locationMocked)
            db.monitoringDao().insert(base.copy(clientId = "mocked", locationMocked = true))
            db.monitoringDao().insert(base)
            assertEquals(
                listOf("mocked"),
                db.monitoringDao().allRecords("monitor-a").filter { it.locationMocked }.map { it.clientId },
            )
        } finally {
            db.close()
        }
    }
}
