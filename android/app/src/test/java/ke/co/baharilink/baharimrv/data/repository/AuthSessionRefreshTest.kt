package ke.co.baharilink.baharimrv.data.repository

import java.util.concurrent.TimeUnit
import ke.co.baharilink.baharimrv.data.local.PendingAuthorization
import ke.co.baharilink.baharimrv.data.local.SessionMetadata
import ke.co.baharilink.baharimrv.data.local.SessionMetadataSource
import ke.co.baharilink.baharimrv.data.local.SessionSecrets
import ke.co.baharilink.baharimrv.data.local.TokenSet
import ke.co.baharilink.baharimrv.data.local.UserRole
import ke.co.baharilink.baharimrv.data.local.capabilitiesFor
import ke.co.baharilink.baharimrv.data.local.roleFromCode
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/**
 * The session re-read that stops a device showing a role the server no longer grants. It runs on the JVM
 * because [AuthRepository] now depends on [SessionSecrets] and [SessionMetadataSource] rather than the
 * keystore-backed classes. The silent 401 refresh-and-retry is OkHttp's job and is covered by
 * SessionAuthenticatorTest, so this client deliberately carries no authenticator.
 */
class AuthSessionRefreshTest {

    private class Secrets(@Volatile var access: String? = "still-valid-access-token") : SessionSecrets {
        @Volatile var pending: PendingAuthorization? = null
        var cleared = 0

        override fun accessToken(): String? = access
        override fun refreshToken(): String? = "refresh-grant"
        override fun saveTokens(tokens: TokenSet) { access = tokens.accessToken }
        override fun pendingAuthorization(): PendingAuthorization? = pending
        override fun savePendingAuthorization(pending: PendingAuthorization) { this.pending = pending }
        override fun clearPendingAuthorization() { pending = null }
        override fun clearTokens() {
            cleared++
            access = null
            pending = null
        }
    }

    private class Metadata(initial: SessionMetadata) : SessionMetadataSource {
        private val state = MutableStateFlow(initial)
        override val session: Flow<SessionMetadata> get() = state
        override suspend fun save(session: SessionMetadata) { state.value = session }
        override suspend fun clear() { state.value = SessionMetadata() }
    }

    private lateinit var server: MockWebServer
    private lateinit var secrets: Secrets
    private lateinit var metadata: Metadata
    private lateinit var repository: AuthRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        secrets = Secrets()
        metadata = Metadata(
            SessionMetadata(
                issuer = "https://jahazi.example",
                subject = "usr-41",
                displayName = "Amani Bakari",
                role = "field_monitor",
                establishedAtEpochMs = 1_765_000_000_000L,
            ),
        )
        // Short timeouts: one test points this client at a server it has already shut down.
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .client(
                OkHttpClient.Builder()
                    .connectTimeout(2, TimeUnit.SECONDS)
                    .readTimeout(2, TimeUnit.SECONDS)
                    .build(),
            )
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(BahariMrvApi::class.java)
        repository = AuthRepository(api, secrets, metadata)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun meBody(role: String, name: String = "Amani Bakari", id: String = "usr-41"): String =
        """
        {"user":{"id":"$id","email":"amani@example.co.ke","name":"$name","phone":"+254712345678",
         "role":"$role","status":"active","county":"Kwale","region":"Diani"},
         "identity":{"id":"idn-7","userId":"$id","state":"provisioned","did":"did:key:z6Mk","network":"iota"}}
        """.trimIndent()

    @Test
    fun aStaleCachedRoleIsCorrectedFromTheServer() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(meBody("carbon_buyer")))

        repository.refreshSession()

        val refreshed = metadata.session.first()
        assertEquals("carbon_buyer", refreshed.role)
        // The whole point: the tab set is derived from this value, not from what was cached at sign-in.
        assertEquals(UserRole.Buyer, roleFromCode(refreshed.role))
        assertTrue(capabilitiesFor(roleFromCode(refreshed.role)).canBuy)
        assertEquals("Amani Bakari", refreshed.displayName)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aBlankServerNameDoesNotEraseTheLocalOne() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(meBody("project_manager", name = "")))

        repository.refreshSession()

        val refreshed = metadata.session.first()
        assertEquals("project_manager", refreshed.role)
        assertEquals("Amani Bakari", refreshed.displayName)
    }

    @Test
    fun aDeviceWithNoTokenAsksTheServerNothing() = runBlocking {
        secrets.access = null

        repository.refreshSession()

        assertEquals(0, server.requestCount)
        assertEquals("field_monitor", metadata.session.first().role)
        assertNull(secrets.accessToken())
    }

    @Test
    fun aRejectedTokenEndsTheSession() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(204))

        repository.refreshSession()

        assertEquals(1, secrets.cleared)
        assertNull(secrets.accessToken())
        assertFalse(metadata.session.first().isAuthenticated)
    }

    @Test
    fun anUnreachableServerLeavesTheCachedSessionUsable() = runBlocking {
        server.shutdown()

        // refreshSession propagates the transport failure rather than reporting a silent success, which is
        // why AuthViewModel wraps the launch-time re-read in runCatching.
        val outcome = runCatching { repository.refreshSession() }

        assertTrue(outcome.isFailure)
        assertEquals("field_monitor", metadata.session.first().role)
        assertEquals("still-valid-access-token", secrets.accessToken())
        assertEquals(0, secrets.cleared)
    }
}
