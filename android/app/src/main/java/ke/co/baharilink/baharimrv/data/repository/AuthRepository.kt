package ke.co.baharilink.baharimrv.data.repository

import android.net.Uri
import java.net.URI
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import ke.co.baharilink.baharimrv.BuildConfig
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.PendingAuthorization
import ke.co.baharilink.baharimrv.data.local.SessionMetadata
import ke.co.baharilink.baharimrv.data.local.SessionMetadataSource
import ke.co.baharilink.baharimrv.data.local.SessionSecrets
import ke.co.baharilink.baharimrv.data.local.TokenSet
import ke.co.baharilink.baharimrv.data.local.UserScope
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.data.remote.FederationExchangeRequest
import ke.co.baharilink.baharimrv.data.remote.LoginRequest
import ke.co.baharilink.baharimrv.data.remote.LoginResponse
import ke.co.baharilink.baharimrv.data.remote.RegisterRequest
import ke.co.baharilink.baharimrv.domain.Pkce
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.CopyFailure
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import retrofit2.HttpException

/** The server's own registration floor; a shorter password is rejected on the wire. */
private const val MIN_PASSWORD = 12

/**
 * Two ways in, one session shape out. A Jahazi token is never replayed against the
 * API: the backend redeems the authorization code and issues its own session token,
 * so every BahariMRV authorisation keys off a BahariMRV account.
 */
/**
 * What the ViewModels drive, as a port. The repository is a final class wired to a keystore and a
 * Context, so a ViewModel that re-reads the session on launch can only be tested against this.
 * Defaults are absent on purpose: every caller states the mode and the county it means.
 */
interface AuthGateway {
    val session: Flow<SessionMetadata>
    val isConfigured: Boolean

    fun hasLocalSession(): Boolean

    suspend fun signInWithPassword(email: String, password: String)
    suspend fun register(
        email: String,
        password: String,
        name: String,
        phone: String,
        role: String,
        county: String?,
        region: String?,
    ): Boolean

    suspend fun beginAuthorization(mode: String): Uri
    suspend fun completeAuthorization(callback: Uri)
    suspend fun linkJahazi(callback: Uri)
    suspend fun refreshSession()
    suspend fun signOut()
}

@Singleton
class AuthRepository @Inject constructor(
    private val api: BahariMrvApi,
    private val secureStore: SessionSecrets,
    private val metadataStore: SessionMetadataSource,
) : AuthGateway {
    override val session = metadataStore.session
    override val isConfigured: Boolean = BuildConfig.AUTH_CONFIGURED

    /**
     * Set by [MonitoringRepository] so signing out can drop exactly one account's cached rows.
     * Hilt cannot inject the monitoring repository here without a dependency cycle, so the
     * owner-scoped cleanup travels through this seam. Null in unit tests that never sign out.
     */
    internal var localCachePurge: (suspend (UserScope) -> Unit)? = null

    /**
     * Set by [MonitoringRepository] so the first account to sign in on an upgraded handset takes over
     * the cached rows the v2 to v3 migration left unowned. The same dependency cycle that makes
     * [localCachePurge] a seam makes this one too. Null in unit tests that never sign in.
     */
    internal var orphanClaim: (suspend (UserScope) -> Unit)? = null

    /** Synchronous check for surfaces that outlive the session, like toasts. */
    override fun hasLocalSession(): Boolean = secureStore.accessToken() != null

    override suspend fun signInWithPassword(email: String, password: String) {
        val trimmed = email.trim()
        if (!(trimmed.contains('@') && trimmed.length > 3)) throw CopyFailure(UiText(R.string.auth_err_email_invalid))
        if (!(password.length >= MIN_PASSWORD)) throw CopyFailure(UiText(R.string.auth_err_password_min, listOf(MIN_PASSWORD)))
        storeSession(api.login(LoginRequest(trimmed, password)), nativeIssuer(), trimmed)
    }

    /**
     * A first registration can return 202 with no token while IOTA provisioning
     * runs. That is reported as recorded-but-not-signed-in, not as a session.
     */
    override suspend fun register(
        email: String,
        password: String,
        name: String,
        phone: String,
        role: String,
        county: String?,
        region: String?,
    ): Boolean {
        val response = api.register(
            RegisterRequest(email.trim(), password, name.trim(), phone.trim().ifBlank { null }, role, county, region),
        )
        if (response.sessionToken.isNullOrEmpty()) return false
        storeSession(response, nativeIssuer(), email)
        return true
    }

    override suspend fun beginAuthorization(mode: String): Uri {
        if (!isConfigured) throw CopyFailure(UiText(R.string.auth_err_sso_not_configured))
        val issuer = federatedIssuer()
        val pending = PendingAuthorization(
            state = Pkce.generateState(),
            verifier = Pkce.generateVerifier(),
            nonce = Pkce.generateNonce(),
            mode = mode,
        )
        secureStore.savePendingAuthorization(pending)
        return Uri.parse("$issuer/authorize").buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", BuildConfig.JAHAZI_CLIENT_ID)
            .appendQueryParameter("redirect_uri", BuildConfig.JAHAZI_REDIRECT_URI)
            .appendQueryParameter("scope", "openid profile email")
            .appendQueryParameter("state", pending.state)
            .appendQueryParameter("nonce", pending.nonce)
            .appendQueryParameter("code_challenge", Pkce.s256Challenge(pending.verifier))
            .appendQueryParameter("code_challenge_method", "S256")
            .build()
    }

    /** Completes a Jahazi sign-in: the backend redeems the code and issues the local session. */
    override suspend fun completeAuthorization(callback: Uri) {
        val pending = requirePending(callback)
        try {
            if (!(pending.mode != MODE_LINK)) throw CopyFailure(UiText(R.string.auth_err_sso_started_for_link))
            storeSession(api.exchangeFederation(federationRequest(callback, pending)), federatedIssuer(), null)
        } finally {
            secureStore.clearPendingAuthorization()
        }
    }

    /** Binds a Jahazi identity to the signed-in account without replacing its session. */
    override suspend fun linkJahazi(callback: Uri) {
        val pending = requirePending(callback)
        if (!(pending.mode == MODE_LINK)) throw CopyFailure(UiText(R.string.auth_err_sso_started_for_signin))
        try {
            api.linkFederation(federationRequest(callback, pending))
            refreshSession()
        } finally {
            secureStore.clearPendingAuthorization()
        }
    }

    /**
     * A token can outlive the role the device last saw, so the session is re-read
     * from the server rather than trusted from local storage.
     */
    override suspend fun refreshSession() {
        if (secureStore.accessToken() == null) return
        // Claimed from the id this device already believes it signed in as, before anything is
        // fetched: the handset that most needs the recovered rows is the one opening offline, and a
        // row is only ever orphaned once, so a second pass reports nothing and stays silent.
        session.firstOrNull()?.subject?.takeIf { it.isNotBlank() }?.let { orphanClaim?.invoke(it) }
        try {
            val me = api.me()
            val current = session.firstOrNull()?.takeIf { it.isAuthenticated } ?: return
            metadataStore.save(
                current.copy(
                    subject = me.user.id,
                    displayName = me.user.name.ifBlank { current.displayName },
                    role = me.user.role,
                ),
            )
        } catch (error: HttpException) {
            if (error.code() == 401 || error.code() == 403) signOut()
        }
    }

    /**
     * The owner id is read before anything is torn down: once the session metadata is cleared there
     * is no way to tell whose cache this was. Tokens go first, so a sync already in flight cannot
     * write an upload state into rows that are about to be deleted.
     *
     * With no readable owner nothing is purged. That is not laziness: the only way to reach it is a
     * session whose subject is blank, and a purge that guessed would delete rows this device holds
     * for somebody else, which have no server copy to recover them.
     */
    override suspend fun signOut() {
        val ownerId = metadataStore.session.firstOrNull()?.subject?.takeIf { it.isNotBlank() }
        runCatching { api.logout() }
        secureStore.clearTokens()
        if (ownerId != null) localCachePurge?.invoke(ownerId)
        metadataStore.clear()
    }

    private fun requirePending(callback: Uri): PendingAuthorization {
        callback.getQueryParameter("error")?.let { error ->
            secureStore.clearPendingAuthorization()
            throw CopyFailure(UiText(R.string.auth_err_sso_denied, listOf(error)))
        }
        val pending = secureStore.pendingAuthorization()
            ?: throw CopyFailure(UiText(R.string.auth_err_sso_no_pending))
        val state = callback.getQueryParameter("state")
            ?: throw CopyFailure(UiText(R.string.auth_err_sso_no_state))
        if (!(Pkce.stateMatches(pending.state, state))) throw CopyFailure(UiText(R.string.auth_err_sso_state_mismatch))
        return pending
    }

    private fun federationRequest(callback: Uri, pending: PendingAuthorization): FederationExchangeRequest {
        val code = callback.getQueryParameter("code")?.takeIf { it.isNotBlank() }
            ?: throw CopyFailure(UiText(R.string.auth_err_sso_no_code))
        return FederationExchangeRequest(
            issuer = federatedIssuer(),
            code = code,
            codeVerifier = pending.verifier,
            nonce = pending.nonce,
            redirectUri = BuildConfig.JAHAZI_REDIRECT_URI,
        )
    }

    private suspend fun storeSession(response: LoginResponse, issuer: String, fallbackName: String?) {
        val token = response.sessionToken
        if (token.isNullOrBlank()) {
            throw CopyFailure(UiText(R.string.auth_err_provisioning_pending))
        }
        secureStore.saveTokens(
            TokenSet(
                accessToken = token,
                refreshToken = response.refreshToken,
                expiresAtEpochMs = parseEpochMs(response.expiresAt),
            ),
        )
        metadataStore.save(
            SessionMetadata(
                issuer = issuer,
                subject = response.user.id,
                displayName = response.user.name.ifBlank { fallbackName.orEmpty() }.ifBlank { "BahariMRV user" },
                role = response.user.role,
                establishedAtEpochMs = System.currentTimeMillis(),
            ),
        )
        // After the session is published, so the scoped flows republish over the claimed rows
        // rather than underneath them. Covers password sign-in, registration, and a first Jahazi
        // exchange: the three ways this device can learn an account exists.
        if (response.user.id.isNotBlank()) orphanClaim?.invoke(response.user.id)
    }

    private fun federatedIssuer(): String {
        val issuer = BuildConfig.JAHAZI_ISSUER_URL.trimEnd('/')
        requireSecure(issuer, "Jahazi")
        return issuer
    }

    private fun nativeIssuer(): String = BuildConfig.API_BASE_URL.trimEnd('/')

    /** HTTPS always; plain HTTP only for a localhost development issuer in a debug build. */
    private fun requireSecure(value: String, label: String) {
        val uri = runCatching { URI(value) }.getOrNull()
        if (!(uri != null && !uri.host.isNullOrBlank())) throw CopyFailure(UiText(R.string.auth_err_endpoint_url, listOf(label)))
        val localDebug = BuildConfig.DEBUG && uri.scheme == "http" &&
            (uri.host == "localhost" || uri.host == "127.0.0.1")
        if (!(uri.scheme == "https" || localDebug)) throw CopyFailure(UiText(R.string.auth_err_endpoint_https, listOf(label)))
    }

    private fun parseEpochMs(value: String?): Long? = value?.let { text ->
        runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
            ?: runCatching { Instant.ofEpochSecond(text.trim().toLong()).toEpochMilli() }.getOrNull()
    }

    companion object {
        const val MODE_LOGIN = "login"
        const val MODE_LINK = "link"
    }
}
