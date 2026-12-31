package ke.co.baharilink.baharimrv.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.concurrent.TimeUnit
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.BahariMrvDatabase
import ke.co.baharilink.baharimrv.data.local.EvidenceEntity
import ke.co.baharilink.baharimrv.data.local.EvidenceKind
import ke.co.baharilink.baharimrv.data.local.EvidenceUploadState
import ke.co.baharilink.baharimrv.data.local.MonitoringRecordEntity
import ke.co.baharilink.baharimrv.data.local.PendingAuthorization
import ke.co.baharilink.baharimrv.data.local.SessionMetadata
import ke.co.baharilink.baharimrv.data.local.SessionMetadataSource
import ke.co.baharilink.baharimrv.data.local.SessionOwner
import ke.co.baharilink.baharimrv.data.local.SessionSecrets
import ke.co.baharilink.baharimrv.data.local.SyncState
import ke.co.baharilink.baharimrv.data.local.TokenSet
import ke.co.baharilink.baharimrv.data.local.UNOWNED_USER_ID
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.sync.SyncScheduler
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/**
 * The claim-on-first-login step TODO.md item 18 lists as a release blocker: rows the v2 to v3 migration
 * had to leave under `UNOWNED_USER_ID` are retagged to the account that signs in, the counts reach a
 * notice, and nothing else on the handset moves. Every endpoint is a MockWebServer except the login that
 * has to succeed, so no network reply can be mistaken for the claim running.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OrphanedCaptureClaimTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private class Owner(initialId: String?) : SessionOwner, SessionMetadataSource {
        private val state = MutableStateFlow(SessionMetadata(subject = initialId.orEmpty()))
        override val session: Flow<SessionMetadata> get() = state

        /** Assigning this republishes the session, exactly as a real sign-in/sign-out does. */
        var id: String?
            get() = state.value.subject.takeIf { it.isNotBlank() }
            set(value) {
                state.value = SessionMetadata(subject = value.orEmpty())
            }

        override suspend fun save(session: SessionMetadata) { state.value = session }
        override suspend fun clear() {
            state.value = SessionMetadata()
        }

        override suspend fun currentOwnerId(): String? = id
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

    /** Counts the pushes instead of enqueueing work: WorkManager is never initialised here. */
    private class CountingScheduler : SyncScheduler(null) {
        var calls = 0
        override fun schedule() {
            calls++
        }
    }

    private lateinit var server: MockWebServer
    private lateinit var api: BahariMrvApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .client(OkHttpClient.Builder().readTimeout(1, TimeUnit.SECONDS).build())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(BahariMrvApi::class.java)
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        File(context.filesDir, "evidence").deleteRecursively()
    }

    private fun record(clientId: String, userId: String, state: SyncState) = MonitoringRecordEntity(
        clientId = clientId,
        userId = userId,
        serverId = if (state == SyncState.ON_DEVICE) null else "srv-$clientId",
        projectId = "p",
        plotId = "plot",
        activityId = "act",
        latitude = 1.0,
        longitude = 2.0,
        gpsAccuracyMeters = 3.0,
        plantedCount = 10,
        aliveCount = 9,
        averageHeightMeters = 1.0,
        species = "sp",
        deviceCapturedAtEpochMs = 100L,
        methodologyVersion = "v1",
        schemaVersion = 1,
        syncState = state,
        contentCommitment = "c-$clientId",
        createdAtEpochMs = 100L,
        updatedAtEpochMs = 100L,
    )

    private fun evidence(clientId: String, recordClientId: String, userId: String) = EvidenceEntity(
        clientId = clientId,
        userId = userId,
        recordClientId = recordClientId,
        kind = EvidenceKind.PHOTO,
        localUri = File(context.filesDir, "evidence/$recordClientId/$clientId").toString(),
        originalFileName = "$clientId.jpg",
        mimeType = "image/jpeg",
        sizeBytes = 10L,
        sha256 = "sha-$clientId",
        capturedAtEpochMs = 100L,
        uploadState = EvidenceUploadState.PENDING,
    )

    private fun loginJson(userId: String) = """
        {"user":{"id":"$userId","email":"m@example.test","name":"Monitor","role":"monitor","status":"active"},
         "identity":{"id":"i1","userId":"$userId","state":"active"},
         "sessionToken":"access","expiresAt":"2030-01-01T00:00:00Z"}
    """.trimIndent()

    /**
     * Room invalidation is asynchronous and the session flow is conflated, so a change can be
     * superseded before it is observed. Re-read until the expected scope shows or the deadline passes.
     */
    private suspend fun <T> Flow<T>.until(expected: T): T {
        val deadline = System.currentTimeMillis() + 5_000L
        var last = first()
        while (last != expected && System.currentTimeMillis() < deadline) {
            delay(50)
            last = first()
        }
        return last
    }

    @Test
    fun claimMovesBothTablesAndLeavesEveryOtherAccountAlone() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        val owner = Owner("monitor-a")
        val scheduler = CountingScheduler()
        try {
            val repository = MonitoringRepository(
                context, db, db.monitoringDao(), db.evidenceDao(), api, scheduler, owner,
                AuthRepository(api, Secrets(), owner),
            )
            db.monitoringDao().insert(record("legacy-draft", UNOWNED_USER_ID, SyncState.ON_DEVICE))
            db.monitoringDao().insert(record("legacy-failed", UNOWNED_USER_ID, SyncState.SYNC_FAILED))
            db.monitoringDao().insert(record("b-draft", "monitor-b", SyncState.ON_DEVICE))
            db.evidenceDao().insertAll(
                listOf(
                    evidence("ev-legacy", "legacy-draft", UNOWNED_USER_ID),
                    evidence("ev-legacy-2", "legacy-failed", UNOWNED_USER_ID),
                    evidence("ev-b", "b-draft", "monitor-b"),
                ),
            )

            repository.claimOrphanedCaptures("monitor-a")

            val claim = repository.recoveredCaptures.value
            assertNotNull(claim)
            assertEquals(2, claim?.records)
            assertEquals(2, claim?.evidenceFiles)
            assertEquals(emptyList<String>(), db.monitoringDao().allRecords(UNOWNED_USER_ID).map { it.clientId })
            assertFalse(db.monitoringDao().ownerIds().contains(UNOWNED_USER_ID))
            assertEquals(
                listOf("legacy-draft", "legacy-failed"),
                db.monitoringDao().allRecords("monitor-a").map { it.clientId },
            )
            // The evidence is only reachable through a record that shares its owner, which is the whole
            // reason both tables are claimed in one transaction.
            assertEquals(listOf("ev-legacy"), db.evidenceDao().forRecord("legacy-draft", "monitor-a").map { it.clientId })
            assertEquals(emptyList<String>(), db.evidenceDao().forRecord("legacy-draft", UNOWNED_USER_ID).map { it.clientId })
            // Another monitor's unsynced draft has a different author and no claim against it.
            assertEquals(listOf("b-draft"), db.monitoringDao().allRecords("monitor-b").map { it.clientId })
            assertEquals(listOf("ev-b"), db.evidenceDao().forRecord("b-draft", "monitor-b").map { it.clientId })
            // A claim is scope, not content: no fingerprint and no sync stamp moved.
            val moved = db.monitoringDao().allRecords("monitor-a")
            assertEquals(listOf(100L, 100L), moved.map { it.updatedAtEpochMs })
            assertEquals(listOf("c-legacy-draft", "c-legacy-failed"), moved.map { it.contentCommitment })
            // And the queue now serves them to the account that claimed them.
            val ids = repository.records.map { rows -> rows.map { it.record.clientId } }
            assertEquals(listOf("legacy-draft", "legacy-failed"), ids.until(listOf("legacy-draft", "legacy-failed")))
            // Recovered captures are usually the only copy, so the claim owes an upload attempt.
            assertEquals(1, scheduler.calls)
        } finally {
            db.close()
        }
    }

    @Test
    fun passwordSignInClaimsBeforeTheScreenIsOpened() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        val owner = Owner(null)
        val scheduler = CountingScheduler()
        try {
            val auth = AuthRepository(api, Secrets(), owner)
            val repository = MonitoringRepository(
                context, db, db.monitoringDao(), db.evidenceDao(), api, scheduler, owner, auth,
            )
            db.monitoringDao().insert(record("legacy-draft", UNOWNED_USER_ID, SyncState.ON_DEVICE))
            db.evidenceDao().insertAll(listOf(evidence("ev-legacy", "legacy-draft", UNOWNED_USER_ID)))
            server.enqueue(MockResponse().setResponseCode(200).setBody(loginJson("monitor-a")))

            auth.signInWithPassword("m@example.test", "sixty-four-char-pass")

            assertEquals(listOf("legacy-draft"), db.monitoringDao().allRecords("monitor-a").map { it.clientId })
            assertEquals(listOf("ev-legacy"), db.evidenceDao().forRecord("legacy-draft", "monitor-a").map { it.clientId })
            assertEquals(R.string.mon_msg_orphans_claimed, repository.recoveredCaptures.value?.notice()?.id)
            assertEquals(1, scheduler.calls)
        } finally {
            db.close()
        }
    }

    @Test
    fun offlineRelaunchClaimsFromThePersistedAccountBeforeTheNetworkIsTouched() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        val owner = Owner("monitor-a")
        try {
            val auth = AuthRepository(api, Secrets(), owner)
            val repository = MonitoringRepository(
                context, db, db.monitoringDao(), db.evidenceDao(), api, CountingScheduler(), owner, auth,
            )
            db.monitoringDao().insert(record("legacy-draft", UNOWNED_USER_ID, SyncState.ON_DEVICE))
            // The only reply available is a failure, so the claim cannot have ridden on a server answer.
            server.enqueue(MockResponse().setResponseCode(503))

            auth.refreshSession()

            assertEquals(listOf("legacy-draft"), db.monitoringDao().allRecords("monitor-a").map { it.clientId })
            assertTrue(db.monitoringDao().allRecords(UNOWNED_USER_ID).isEmpty())
            assertNotNull(repository.recoveredCaptures.value)
        } finally {
            db.close()
        }
    }

    @Test
    fun secondSignInIsSilentAndMovesNothing() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        val owner = Owner("monitor-a")
        val scheduler = CountingScheduler()
        try {
            val repository = MonitoringRepository(
                context, db, db.monitoringDao(), db.evidenceDao(), api, scheduler, owner,
                AuthRepository(api, Secrets(), owner),
            )
            db.monitoringDao().insert(record("a-draft", "monitor-a", SyncState.ON_DEVICE))
            db.evidenceDao().insertAll(listOf(evidence("ev-a", "a-draft", "monitor-a")))

            repository.claimOrphanedCaptures("monitor-a")

            // Nothing was orphaned, so no notice is published: an ordinary sign-in stays silent.
            assertNull(repository.recoveredCaptures.value)
            // And with nothing to back up, no sync is owed and none is queued.
            assertEquals(0, scheduler.calls)
            // The account that already owned its rows keeps exactly them.
            assertEquals(listOf("a-draft"), db.monitoringDao().allRecords("monitor-a").map { it.clientId })
            // A blank scope claims nothing: an unauthenticated session must not adopt a handset's cache.
            repository.claimOrphanedCaptures("")
            repository.claimOrphanedCaptures(null)
            assertEquals(emptyList<String>(), db.monitoringDao().allRecords(UNOWNED_USER_ID).map { it.clientId })
        } finally {
            db.close()
        }
    }

    @Test
    fun acknowledgementClearsTheNoticeAndNothingElse() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        val owner = Owner("monitor-a")
        try {
            val repository = MonitoringRepository(
                context, db, db.monitoringDao(), db.evidenceDao(), api, CountingScheduler(), owner,
                AuthRepository(api, Secrets(), owner),
            )
            db.monitoringDao().insert(record("legacy-draft", UNOWNED_USER_ID, SyncState.ON_DEVICE))
            repository.claimOrphanedCaptures("monitor-a")
            assertNotNull(repository.recoveredCaptures.value)

            repository.acknowledgeRecoveredCaptures()

            assertNull(repository.recoveredCaptures.value)
            // Reading the notice does not undo the recovery; the rows stay where they were filed.
            assertEquals(listOf("legacy-draft"), db.monitoringDao().allRecords("monitor-a").map { it.clientId })
        } finally {
            db.close()
        }
    }
}
