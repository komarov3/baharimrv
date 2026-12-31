package ke.co.baharilink.baharimrv.ui.auth

import android.net.Uri
import java.io.IOException
import ke.co.baharilink.baharimrv.data.local.SessionMetadata
import ke.co.baharilink.baharimrv.data.repository.AuthGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The launch-time session re-read. AuthViewModel fires it from its constructor so a role changed on the
 * server reaches the tab set without a sign-out; these pin that it fires once, only when a session is
 * stored, and never escapes a failure. What the re-read itself does with the response is covered by
 * AuthSessionRefreshTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuthViewModelLaunchTest {

    private class Gateway(localSession: Boolean = true) : AuthGateway {
        val cached = MutableStateFlow(
            SessionMetadata(
                issuer = "https://jahazi.example",
                subject = "usr-41",
                displayName = "Amani Bakari",
                role = "field_monitor",
            ),
        )
        override val session: Flow<SessionMetadata> get() = cached
        override val isConfigured: Boolean = true
        var refreshCalls = 0
        var refreshFailure: Throwable? = null
        private var access: String? = if (localSession) "stored-access-token" else null

        override fun hasLocalSession(): Boolean = access != null

        override suspend fun refreshSession() {
            refreshCalls++
            refreshFailure?.let { throw it }
        }

        override suspend fun signInWithPassword(email: String, password: String) = Unit

        override suspend fun register(
            email: String,
            password: String,
            name: String,
            phone: String,
            role: String,
            county: String?,
            region: String?,
        ): Boolean = true

        override suspend fun beginAuthorization(mode: String): Uri = Uri.EMPTY
        override suspend fun completeAuthorization(callback: Uri) = Unit
        override suspend fun linkJahazi(callback: Uri) = Unit
        override suspend fun signOut() { access = null }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun aStoredSessionIsReReadOnceWhenTheShellStarts() {
        val gateway = Gateway()

        AuthViewModel(gateway)

        assertEquals(1, gateway.refreshCalls)
    }

    @Test
    fun aDeviceWithNoStoredSessionAsksTheServerNothing() {
        val gateway = Gateway(localSession = false)

        AuthViewModel(gateway)

        assertEquals(0, gateway.refreshCalls)
        assertEquals("field_monitor", gateway.cached.value.role)
    }

    @Test
    fun aFailedReReadLeavesTheCachedSessionServingTheShell() {
        val gateway = Gateway().apply { refreshFailure = IOException("no route to host") }

        AuthViewModel(gateway)

        // The failure is swallowed rather than crashing the process, and it clears nothing.
        assertEquals(1, gateway.refreshCalls)
        assertTrue(gateway.hasLocalSession())
    }
}
