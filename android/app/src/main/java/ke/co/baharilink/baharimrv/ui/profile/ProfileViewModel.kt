package ke.co.baharilink.baharimrv.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonParser
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.data.remote.IdentityProfileDto
import ke.co.baharilink.baharimrv.data.remote.LinkedPlatformDto
import ke.co.baharilink.baharimrv.data.remote.SetPasswordRequest
import ke.co.baharilink.baharimrv.data.repository.AuthRepository
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.ui.components.LoadState
import ke.co.baharilink.baharimrv.ui.components.readableMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException

data class ProfileUiState(
    val identity: LoadState<IdentityProfileDto>? = null,
    val links: LoadState<List<LinkedPlatformDto>>? = null,
    val working: Boolean = false,
    val message: String? = null,
    val warning: String? = null,
    val error: String? = null,
)

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val repository: ProjectRepository,
    private val api: BahariMrvApi,
    authRepository: AuthRepository,
) : ViewModel() {
    val session = authRepository.session

    private val _state = MutableStateFlow(ProfileUiState())
    val state = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(identity = LoadState.Loading, links = LoadState.Loading, warning = null) }
            fetchIdentity()
            fetchLinks()
        }
    }

    fun refreshLinks() {
        viewModelScope.launch {
            _state.update { it.copy(links = LoadState.Loading) }
            fetchLinks()
        }
    }

    private suspend fun fetchIdentity() {
        try {
            val profile = repository.identity()
            _state.update { it.copy(identity = LoadState.Success(profile)) }
        } catch (error: Exception) {
            _state.update { it.copy(identity = LoadState.Error(profileServerMessage(error))) }
        }
    }

    private suspend fun fetchLinks() {
        try {
            val links = repository.links().links
            _state.update { it.copy(links = LoadState.Success(links)) }
        } catch (error: Exception) {
            _state.update { it.copy(links = LoadState.Error(profileServerMessage(error))) }
        }
    }

    /** Provisioning is retried by the server; this device only reports the state it gets back. */
    fun retryProvisioning() {
        viewModelScope.launch {
            _state.update { it.copy(working = true, error = null, message = null, warning = null) }
            try {
                val profile = repository.retryIdentity()
                _state.update {
                    it.copy(
                        working = false,
                        identity = LoadState.Success(profile),
                        message = "Provisioning state is now ${profile.status}.",
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(working = false, error = profileServerMessage(error)) }
            }
        }
    }

    fun unlinkPlatform(link: LinkedPlatformDto) {
        if (link.status.equals("revoked", ignoreCase = true) || link.status.equals("unlinked", ignoreCase = true)) {
            _state.update { it.copy(warning = "${link.platform} is already marked ${link.status}.", message = null, error = null) }
            refreshLinks()
            return
        }
        val linkId = link.id?.trim().orEmpty()
        if (linkId.isEmpty()) {
            _state.update {
                it.copy(
                    error = "Server link ID is unavailable for ${link.platform}; refreshing links from the server.",
                    message = null,
                    warning = null,
                )
            }
            refreshLinks()
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(working = true, error = null, message = null, warning = null) }
            try {
                api.unlinkPlatform(linkId).close()
                _state.update { it.copy(working = false, message = "Unlinked ${link.platform}.") }
                fetchLinks()
                fetchIdentity()
            } catch (error: Exception) {
                if (error is HttpException && error.code() == 404) {
                    _state.update { it.copy(working = false, message = "Link is already unlinked or not found", error = null) }
                    fetchLinks()
                    fetchIdentity()
                } else {
                    _state.update { it.copy(working = false, error = profileServerMessage(error)) }
                }
            }
        }
    }

    /**
     * Asks the server to resume custodial identity recovery after password step-up.
     * No key material or mnemonic ever touches this device; the result is the server's state.
     */
    fun recoverIdentity(password: String) {
        if (password.isBlank()) {
            _state.update { it.copy(error = "Enter your local confirmation password to recover identity.", message = null, warning = null) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(working = true, error = null, message = null, warning = null) }
            try {
                val result = api.recoverIdentity(mapOf("password" to password))
                val serverMessage = result.get("message")
                    ?.takeIf { it.isJsonPrimitive }?.asString
                    ?.takeIf { it.isNotBlank() }
                val returnedState = runCatching { result.getAsJsonObject("identity") }.getOrNull()
                    ?.get("state")?.takeIf { it.isJsonPrimitive }?.asString
                val fresh = runCatching { api.identity() }.getOrNull()
                val freshStatus = fresh?.status ?: returnedState

                _state.update { current ->
                    val nextIdentity = fresh?.let { LoadState.Success(it) } ?: current.identity
                    when {
                        serverMessage != null -> current.copy(
                            working = false,
                            identity = nextIdentity,
                            warning = "Recovery not yet complete: $serverMessage",
                            message = null,
                        )
                        freshStatus.equals("active", ignoreCase = true) -> current.copy(
                            working = false,
                            identity = nextIdentity,
                            message = "Identity is active",
                            warning = null,
                        )
                        else -> current.copy(
                            working = false,
                            identity = nextIdentity,
                            message = "Recovery requested; server identity state is ${freshStatus ?: "unknown"}.",
                            warning = null,
                        )
                    }
                }
            } catch (error: Exception) {
                val httpDetails = (error as? HttpException)?.let(::readProfileHttpError)
                val isStepUpFailure = httpDetails != null &&
                    (httpDetails.first == 403 || httpDetails.second == "step_up_failed")
                _state.update {
                    it.copy(
                        working = false,
                        error = if (isStepUpFailure) {
                            "Password confirmation failed — check your local password"
                        } else if (httpDetails != null) {
                            formatProfileHttpError(httpDetails.first, httpDetails.second, httpDetails.third)
                        } else {
                            profileServerMessage(error)
                        },
                        message = null,
                        warning = null,
                    )
                }
            }
        }
    }

    fun setConfirmationPassword(currentPassword: String, newPassword: String) {
        if (newPassword.length !in 12..128) {
            _state.update { it.copy(error = "New password must be 12 to 128 characters.", message = null, warning = null) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(working = true, error = null, message = null, warning = null) }
            try {
                api.setPassword(SetPasswordRequest(currentPassword = currentPassword, newPassword = newPassword))
                _state.update {
                    it.copy(
                        working = false,
                        message = "Local confirmation password saved. You can now confirm sensitive actions with it.",
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(working = false, error = profileServerMessage(error)) }
            }
        }
    }
}

private fun readProfileHttpError(error: HttpException): Triple<Int, String?, String?> {
    val raw = runCatching { error.response()?.errorBody()?.string() }.getOrNull()
    if (raw.isNullOrBlank()) return Triple(error.code(), null, null)
    val (code, message) = runCatching {
        val root = JsonParser.parseString(raw).asJsonObject
        val errorObject = root.get("error")?.takeIf { it.isJsonObject }?.asJsonObject
        val parsedCode = (errorObject?.get("code") ?: root.get("code"))?.takeIf { it.isJsonPrimitive }?.asString
        val parsedMessage = (errorObject?.get("message") ?: root.get("message"))?.takeIf { it.isJsonPrimitive }?.asString
        parsedCode to parsedMessage
    }.getOrDefault(null to null)
    return Triple(error.code(), code, message)
}

private fun formatProfileHttpError(status: Int, code: String?, message: String?): String {
    if (!message.isNullOrBlank()) return if (!code.isNullOrBlank()) "$message ($code)" else message
    return when (status) {
        400 -> "The server rejected the request as invalid (HTTP 400)."
        403 -> "The server refused this action (HTTP 403)."
        404 -> "The requested record was not found on the server (HTTP 404)."
        else -> "Server request failed (HTTP $status). No success state has been assumed."
    }
}

internal fun profileServerMessage(error: Throwable): String {
    if (error is HttpException) {
        val (status, code, message) = readProfileHttpError(error)
        return formatProfileHttpError(status, code, message)
    }
    return error.readableMessage()
}
