package ke.co.baharilink.baharimrv.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map

private val Context.sessionDataStore by preferencesDataStore(name = "session_metadata")

data class SessionMetadata(
    val issuer: String = "",
    val subject: String = "",
    val displayName: String = "",
    val role: String = "",
    val establishedAtEpochMs: Long = 0L,
) {
    val isAuthenticated: Boolean get() = issuer.isNotBlank() && subject.isNotBlank()
}

data class TokenSet(
    val accessToken: String,
    val refreshToken: String?,
    val expiresAtEpochMs: Long?,
)

/** The token half of the session, narrow enough for the OkHttp authenticator to fake in tests. */
interface TokenStore {
    fun accessToken(): String?
    fun refreshToken(): String?
    fun saveTokens(tokens: TokenSet)
}

/**
 * Everything the auth flow does with the encrypted store. A port rather than
 * [SecureSessionStore] itself because EncryptedSharedPreferences needs a live
 * AndroidKeyStore, so the class cannot be constructed in a JVM test.
 */
interface SessionSecrets : TokenStore {
    fun pendingAuthorization(): PendingAuthorization?
    fun savePendingAuthorization(pending: PendingAuthorization)
    fun clearPendingAuthorization()
    fun clearTokens()
}

data class PendingAuthorization(
    val state: String,
    val verifier: String,
    val nonce: String,
    val mode: String,
)

@Singleton
class SecureSessionStore @Inject constructor(@ApplicationContext context: Context) : SessionSecrets {
    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val secrets: SharedPreferences = EncryptedSharedPreferences.create(
        context,
        "sovereign_session_secrets",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    override fun accessToken(): String? = secrets.getString("access_token", null)
    override fun refreshToken(): String? = secrets.getString("refresh_token", null)

    override fun saveTokens(tokens: TokenSet) {
        secrets.edit()
            .putString("access_token", tokens.accessToken)
            .putString("refresh_token", tokens.refreshToken)
            .apply {
                if (tokens.expiresAtEpochMs == null) remove("expires_at")
                else putLong("expires_at", tokens.expiresAtEpochMs)
            }
            .apply()
    }

    override fun savePendingAuthorization(pending: PendingAuthorization) {
        secrets.edit()
            .putString("pending_state", pending.state)
            .putString("pending_verifier", pending.verifier)
            .putString("pending_nonce", pending.nonce)
            .putString("pending_mode", pending.mode)
            .apply()
    }

    override fun pendingAuthorization(): PendingAuthorization? {
        val state = secrets.getString("pending_state", null)
        val verifier = secrets.getString("pending_verifier", null)
        val nonce = secrets.getString("pending_nonce", null)
        val mode = secrets.getString("pending_mode", null)
        return if (state == null || verifier == null || nonce == null || mode == null) null
        else PendingAuthorization(state, verifier, nonce, mode)
    }

    override fun clearPendingAuthorization() {
        secrets.edit()
            .remove("pending_state")
            .remove("pending_verifier")
            .remove("pending_nonce")
            .remove("pending_mode")
            .apply()
    }

    override fun clearTokens() {
        secrets.edit()
            .remove("access_token")
            .remove("refresh_token")
            .remove("expires_at")
            .apply()
        clearPendingAuthorization()
    }
}

/** The non-secret half of the session: who is signed in, in what role. */
interface SessionMetadataSource {
    val session: Flow<SessionMetadata>
    suspend fun save(session: SessionMetadata)
    suspend fun clear()
}

/**
 * The single source the cache scopes its rows against: the subject id of the account that
 * owns them, or null while nobody is signed in. Kept separate from [SessionSecrets] because
 * the owner id is not a secret and lives in plain preferences.
 */
interface SessionOwner {
    suspend fun currentOwnerId(): String?

    /** The signed-in account's subject id, or null while nobody is signed in. */
    val session: Flow<SessionMetadata>
}

@Singleton
class SessionMetadataStore @Inject constructor(@ApplicationContext private val context: Context) :
    SessionMetadataSource, SessionOwner {
    private object Keys {
        val issuer = stringPreferencesKey("issuer")
        val subject = stringPreferencesKey("subject")
        val displayName = stringPreferencesKey("display_name")
        val role = stringPreferencesKey("role")
        val establishedAt = longPreferencesKey("established_at")
    }

    override val session: Flow<SessionMetadata> = context.sessionDataStore.data.map { values ->
        SessionMetadata(
            issuer = values[Keys.issuer].orEmpty(),
            subject = values[Keys.subject].orEmpty(),
            displayName = values[Keys.displayName].orEmpty(),
            role = values[Keys.role].orEmpty(),
            establishedAtEpochMs = values[Keys.establishedAt] ?: 0L,
        )
    }

    override suspend fun save(session: SessionMetadata) {
        context.sessionDataStore.edit { values ->
            values[Keys.issuer] = session.issuer
            values[Keys.subject] = session.subject
            values[Keys.displayName] = session.displayName
            values[Keys.role] = session.role
            values[Keys.establishedAt] = session.establishedAtEpochMs
        }
    }

    override suspend fun clear() {
        context.sessionDataStore.edit { it.clear() }
    }

    override suspend fun currentOwnerId(): String? =
        session.firstOrNull()?.subject?.takeIf { it.isNotBlank() }
}
