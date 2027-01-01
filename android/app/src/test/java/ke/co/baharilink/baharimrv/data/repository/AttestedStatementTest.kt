package ke.co.baharilink.baharimrv.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.TimeUnit
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.BahariMrvDatabase
import ke.co.baharilink.baharimrv.data.local.PendingAuthorization
import ke.co.baharilink.baharimrv.data.local.SessionMetadata
import ke.co.baharilink.baharimrv.data.local.SessionMetadataSource
import ke.co.baharilink.baharimrv.data.local.SessionOwner
import ke.co.baharilink.baharimrv.data.local.SessionSecrets
import ke.co.baharilink.baharimrv.data.local.TokenSet
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.domain.ATTESTATION_STATEMENT
import ke.co.baharilink.baharimrv.sync.SyncScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/**
 * The affirmation is a fact about the record, not about the build. Since schema 5 the capture sheet's
 * sentence is stored per record and hashed into its commitment, which makes one thing testable that
 * used to be only a comment: the words on screen have to be the words in the row, in whichever language
 * the monitor was reading. Nothing here talks to a server — saving is a local write.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AttestedStatementTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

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

    private fun repository(db: BahariMrvDatabase): MonitoringRepository {
        val owner = Owner("monitor-a")
        return MonitoringRepository(
            context, db, db.monitoringDao(), db.evidenceDao(), api, SyncScheduler(null), owner,
            AuthRepository(api, Secrets(), owner),
        )
    }

    private fun capture() = CaptureInput(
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
        coordinateAcknowledged = true,
        coordinateSource = "gps",
    )

    @Test
    fun theSentenceOnTheSheetIsTheSentenceTheRecordCarries() = runBlocking {
        assertEquals(
            "the capture sheet must show exactly what the queue sends",
            ATTESTATION_STATEMENT, context.getString(R.string.mon_attest_label),
        )
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        try {
            val id = repository(db).saveCapture(capture(), emptyList())
            val row = requireNotNull(db.monitoringDao().getRecord(id, "monitor-a"))
            assertEquals(ATTESTATION_STATEMENT, row.attestedStatement)
            assertTrue("the affirmation is timestamped at the save", row.attestedAtEpochMs > 0L)
            assertTrue(row.attestedAtEpochMs <= System.currentTimeMillis())
        } finally {
            db.close()
        }
    }

    @Test
    fun aSwahiliMonitorRecordsTheSwahiliSentence() = runBlocking {
        val swahili = "Niliandika uchunguzi huu kwenye kigawo na ninathibitisha kuwa unaeleza nilichopima."
        RuntimeEnvironment.setQualifiers("+sw")
        try {
            assertNotEquals(
                "a translated affirmation must not collapse onto the English constant",
                ATTESTATION_STATEMENT, context.getString(R.string.mon_attest_label),
            )
            assertEquals(swahili, context.getString(R.string.mon_attest_label))
            val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
            try {
                val id = repository(db).saveCapture(capture(), emptyList())
                assertEquals(
                    swahili, requireNotNull(db.monitoringDao().getRecord(id, "monitor-a")).attestedStatement,
                )
            } finally {
                db.close()
            }
        } finally {
            RuntimeEnvironment.setQualifiers("")
        }
    }
}
