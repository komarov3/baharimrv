package ke.co.baharilink.baharimrv.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.concurrent.TimeUnit
import ke.co.baharilink.baharimrv.data.local.BahariMrvDatabase
import ke.co.baharilink.baharimrv.R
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/**
 * The account-switch contract a shared field phone depends on: signing out drops one monitor's cached
 * captures and media queue, while the next monitor's unsynced work — and any row nobody owns yet —
 * stays exactly where it was. Every endpoint here is a MockWebServer that never answers, so no network
 * call can mask whether the purge ran.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MonitoringRepositoryScopeTest {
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

    /** Enqueues nothing: WorkManager is never initialised in these tests. */
    private class NoopScheduler : SyncScheduler(null)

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

    private fun writeMedia(recordClientId: String) {
        val dir = File(context.filesDir, "evidence/$recordClientId")
        dir.mkdirs()
        File(dir, "media").writeText("bytes")
    }

    /**
     * Room invalidation is asynchronous and the session flow is conflated, so a switch can be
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
    fun scopedFlowsFollowTheSignedInAccountAndNothingOtherwise() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        val owner = Owner("monitor-b")
        try {
            val repository = MonitoringRepository(
                context, db, db.monitoringDao(), db.evidenceDao(), api, NoopScheduler(), owner,
                AuthRepository(api, Secrets(), owner),
            )
            db.monitoringDao().insert(record("b-1", "monitor-b", SyncState.ON_DEVICE))
            // The media queue is gated on the record already having a server id, so this row models
            // a published capture whose photo is still waiting to upload. It counts as pending too:
            // b-1 covers the ON_DEVICE branch and b-2 the SUBMITTED branch of the queue query.
            db.monitoringDao().insert(record("b-2", "monitor-b", SyncState.SUBMITTED))
            db.evidenceDao().insertAll(listOf(evidence("ev-b", "b-2", "monitor-b")))

            val clientIds: Flow<List<String>> = repository.records.map { rows -> rows.map { it.record.clientId } }
            assertEquals(listOf("b-1", "b-2"), clientIds.until(listOf("b-1", "b-2")))
            assertEquals(1, repository.pendingCount.until(1))
            assertEquals(1, repository.pendingEvidenceCount.until(1))

            // Same rows, different account: the previous monitor's cache is unreachable.
            owner.id = "monitor-a"
            assertEquals(emptyList<String>(), clientIds.until(emptyList()))
            assertEquals(0, repository.pendingCount.first())
            assertEquals(0, repository.conflictCount.first())
            assertEquals(0, repository.failedCount.first())
            assertEquals(0, repository.pendingEvidenceCount.first())
            assertEquals(0, repository.failedEvidenceCount.first())
        } finally {
            db.close()
        }
    }

    @Test
    fun signOutPurgesOnlyTheSigningOutUsersRowsAndMedia() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        val owner = Owner("monitor-a")
        try {
            repeat(3) { server.enqueue(MockResponse().setResponseCode(503)) }
            val auth = AuthRepository(api, Secrets(), owner)
            MonitoringRepository(
                context, db, db.monitoringDao(), db.evidenceDao(), api, NoopScheduler(), owner, auth,
            )
            db.monitoringDao().insert(record("a-draft", "monitor-a", SyncState.ON_DEVICE))
            db.monitoringDao().insert(record("b-draft", "monitor-b", SyncState.SYNC_FAILED))
            db.monitoringDao().insert(record("legacy", UNOWNED_USER_ID, SyncState.ON_DEVICE))
            db.evidenceDao().insertAll(
                listOf(
                    evidence("ev-a", "a-draft", "monitor-a"),
                    evidence("ev-b", "b-draft", "monitor-b"),
                    evidence("ev-legacy", "legacy", UNOWNED_USER_ID),
                ),
            )
            listOf("a-draft", "b-draft", "legacy").forEach(::writeMedia)

            auth.signOut()

            assertTrue(db.monitoringDao().allRecords("monitor-a").isEmpty())
            assertTrue(db.evidenceDao().forRecord("a-draft", "monitor-a").isEmpty())
            assertFalse(File(context.filesDir, "evidence/a-draft").exists())

            // The other monitor's unsynced draft has no server copy, so it must survive.
            assertEquals(listOf("b-draft"), db.monitoringDao().allRecords("monitor-b").map { it.clientId })
            assertEquals(listOf("ev-b"), db.evidenceDao().forRecord("b-draft", "monitor-b").map { it.clientId })
            assertTrue(File(context.filesDir, "evidence/b-draft/media").exists())
            // So does anything recorded before ownership existed.
            assertEquals(listOf("legacy"), db.monitoringDao().allRecords(UNOWNED_USER_ID).map { it.clientId })
            assertTrue(File(context.filesDir, "evidence/legacy/media").exists())
        } finally {
            db.close()
        }
    }

    private fun historyRowJson(serverId: String, clientId: String) = """
        [{"id":"$serverId","clientId":"$clientId","monitorId":"monitor-a","species":"Rhizophora mucronata","plantedCount":10,"aliveCount":9,"averageHeightMetres":"1.4","syncStatus":"submitted"}]
    """.trimIndent()

    @Test
    fun serverHistoryPullsEveryActivityAndMergesItOnce() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        val owner = Owner("monitor-a")
        try {
            val repository = MonitoringRepository(
                context, db, db.monitoringDao(), db.evidenceDao(), api, NoopScheduler(), owner,
                AuthRepository(api, Secrets(), owner),
            )
            val ids = (1..25).map { "act-%02d".format(it) }
            ids.forEach { id ->
                server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                    .setBody(historyRowJson("srv-$id", "c-$id")))
            }
            val input = listOf("") + ids + listOf(ids.first())
            assertTrue(repository.mergeServerHistory(input, "p1", ids.associateWith { "plot-$it" }))
            assertEquals(25, server.requestCount)
            val paths = (1..25).map { requireNotNull(server.takeRequest(2, TimeUnit.SECONDS)).path }
            assertEquals(ids.map { "/api/v1/activities/$it/monitoring-records" }, paths)
            val rows = db.monitoringDao().allRecords("monitor-a")
            assertEquals(25, rows.size)
            val last = rows.first { it.activityId == "act-25" }
            assertEquals("srv-act-25", last.serverId)
            assertEquals("plot-act-25", last.plotId)
            assertEquals("c-act-25", last.clientId)

            // A second refresh of the same project re-fetches everything and inserts no duplicates.
            repeat(25) { server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("[]")) }
            assertTrue(repository.mergeServerHistory(ids, "p1"))
            assertEquals(50, server.requestCount)
            assertEquals(25, db.monitoringDao().allRecords("monitor-a").size)
        } finally {
            db.close()
        }
    }

    @Test
    fun aFailedActivityLeavesOthersMergedAndReportsFalse() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        val owner = Owner("monitor-a")
        try {
            val repository = MonitoringRepository(
                context, db, db.monitoringDao(), db.evidenceDao(), api, NoopScheduler(), owner,
                AuthRepository(api, Secrets(), owner),
            )
            val ids = (1..23).map { "act-%02d".format(it) }
            val failed = setOf("act-05", "act-23")
            ids.forEach { id ->
                if (id in failed) {
                    server.enqueue(MockResponse().setResponseCode(503).setBody("{}"))
                } else {
                    server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                        .setBody(historyRowJson("srv-$id", "c-$id")))
                }
            }
            assertFalse("two failed fetches must not report full success", repository.mergeServerHistory(ids, "p1"))
            assertEquals(23, server.requestCount)
            assertEquals(21, db.monitoringDao().allRecords("monitor-a").size)
            assertTrue(db.monitoringDao().allRecords("monitor-a").none { it.activityId == "act-23" })

            // Signed-out / unknown owner stays refused without any network call.
            owner.id = null
            assertFalse(repository.mergeServerHistory(ids, "p1"))
            assertEquals(23, server.requestCount)
        } finally {
            db.close()
        }
    }

    @Test
    fun theHistoryNoticeHasBothLocales() {
        val en = context.getString(R.string.mon_notice_history_refresh)
        assertTrue(en.contains("Server history"))
        RuntimeEnvironment.setQualifiers("+sw")
        try {
            val sw = context.getString(R.string.mon_notice_history_refresh)
            assertEquals("Imeshindikana kusasisha rekodi za seva kikamilifu; baadhi ya rekodi za shughuli zinaweza kukosekana", sw)
            assertNotEquals(en, sw)
        } finally {
            RuntimeEnvironment.setQualifiers("")
        }
    }
}
