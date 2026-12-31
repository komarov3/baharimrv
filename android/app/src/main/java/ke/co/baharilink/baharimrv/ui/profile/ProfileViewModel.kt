package ke.co.baharilink.baharimrv.ui.profile

import ke.co.baharilink.baharimrv.ui.components.readableMessageText
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonParser
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.data.remote.IdentityProfileDto
import ke.co.baharilink.baharimrv.data.remote.LinkedPlatformDto
import ke.co.baharilink.baharimrv.data.remote.SetPasswordRequest
import ke.co.baharilink.baharimrv.data.repository.AuthGateway
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.LoadState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException

data class ProfileUiState(
    val identity: LoadState<IdentityProfileDto>? = null,
    val links: LoadState<List<LinkedPlatformDto>>? = null,
    val working: Boolean = false,
    // Named copy, not baked English: the surface resolves these, so switching language
    // re-renders an alert that was raised before the switch.
    val message: UiText? = null,
    val warning: UiText? = null,
    val error: UiText? = null,
)

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val repository: ProjectRepository,
    private val api: BahariMrvApi,
    authRepository: AuthGateway,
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
            _state.update { it.copy(identity = LoadState.Error(profileServerMessageUi(error))) }
        }
    }

    private suspend fun fetchLinks() {
        try {
            val links = repository.links().links
            _state.update { it.copy(links = LoadState.Success(links)) }
        } catch (error: Exception) {
            _state.update { it.copy(links = LoadState.Error(profileServerMessageUi(error))) }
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
                        message = UiText(R.string.prof_msg_provisioning_state, listOf(profile.status)),
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(working = false, error = profileServerMessageUi(error)) }
            }
        }
    }

    fun unlinkPlatform(link: LinkedPlatformDto) {
        if (link.status.equals("revoked", ignoreCase = true) || link.status.equals("unlinked", ignoreCase = true)) {
            _state.update {
                it.copy(
                    warning = UiText(R.string.prof_warn_already_marked, listOf(link.platform, link.status)),
                    message = null,
                    error = null,
                )
            }
            refreshLinks()
            return
        }
        val linkId = link.id?.trim().orEmpty()
        if (linkId.isEmpty()) {
            _state.update {
                it.copy(
                    error = UiText(R.string.prof_err_link_id_unavailable, listOf(link.platform)),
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
                _state.update {
                    it.copy(working = false, message = UiText(R.string.prof_msg_unlinked, listOf(link.platform)))
                }
                fetchLinks()
                fetchIdentity()
            } catch (error: Exception) {
                if (error is HttpException && error.code() == 404) {
                    _state.update {
                        it.copy(
                            working = false,
                            message = UiText(R.string.prof_msg_link_already_unlinked),
                            error = null,
                        )
                    }
                    fetchLinks()
                    fetchIdentity()
                } else {
                    _state.update { it.copy(working = false, error = profileServerMessageUi(error)) }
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
            _state.update {
                it.copy(
                    error = UiText(R.string.prof_err_recovery_password_required),
                    message = null,
                    warning = null,
                )
            }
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
                            warning = UiText(R.string.prof_warn_recovery_incomplete, listOf(serverMessage)),
                            message = null,
                        )
                        freshStatus.equals("active", ignoreCase = true) -> current.copy(
                            working = false,
                            identity = nextIdentity,
                            message = UiText(R.string.prof_msg_identity_active),
                            warning = null,
                        )
                        else -> current.copy(
                            working = false,
                            identity = nextIdentity,
                            message = UiText(
                                R.string.prof_msg_recovery_requested,
                                listOf(freshStatus ?: "unknown"),
                            ),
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
                            UiText(R.string.prof_err_step_up_failed)
                        } else if (httpDetails != null) {
                            profileHttpErrorUi(httpDetails.first, httpDetails.second, httpDetails.third)
                        } else {
                            profileServerMessageUi(error)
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
            _state.update {
                it.copy(
                    error = UiText(R.string.prof_err_password_length),
                    message = null,
                    warning = null,
                )
            }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(working = true, error = null, message = null, warning = null) }
            try {
                api.setPassword(SetPasswordRequest(currentPassword = currentPassword, newPassword = newPassword))
                _state.update {
                    it.copy(
                        working = false,
                        message = UiText(R.string.prof_msg_password_saved),
                    )
                }
            } catch (error: Exception) {
                _state.update { it.copy(working = false, error = profileServerMessageUi(error)) }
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

/**
 * A failed request named by resource rather than baked as English, so the load failures and the
 * alerts under the certificate re-render after a language switch. A message the server wrote is passed
 * through untouched: it is data, not the app's copy, and reads the same either way.
 */
private fun profileHttpErrorUi(status: Int, code: String?, message: String?): UiText =
    if (!message.isNullOrBlank()) {
        if (!code.isNullOrBlank()) {
            UiText(R.string.common_server_message_with_code, listOf(message, code))
        } else {
            UiText(R.string.mon_text_raw, listOf(message))
        }
    } else {
        when (status) {
            400 -> UiText(R.string.prof_err_http_400)
            403 -> UiText(R.string.prof_err_http_403)
            404 -> UiText(R.string.prof_err_http_404)
            else -> UiText(R.string.prof_err_http_generic, listOf(status))
        }
    }

private fun profileServerMessageUi(error: Throwable): UiText =
    if (error is HttpException) {
        val (status, code, message) = readProfileHttpError(error)
        profileHttpErrorUi(status, code, message)
    } else {
        UiText(R.string.mon_text_raw, listOf(error.readableMessageText()))
    }
