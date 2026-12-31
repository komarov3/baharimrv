package ke.co.baharilink.baharimrv.ui.verification

import ke.co.baharilink.baharimrv.domain.verificationErrorMessageText
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.remote.QueueItemDto
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.ui.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The queue's failure copy: the offline and generic sentences are app-owned and translatable, the
 * documented API envelope is the server's wording and stays as it arrived.
 */
internal fun Throwable.verificationErrorText(): UiText = verificationErrorMessageText()

/**
 * The last completed fetch plus how far it got. Readiness bucketing lives in [VerifierQueue] so the
 * screen and any other consumer count rows the same way. `loadedAt` is the client's own clock when the
 * response arrived — it labels the freshness of the read, not any server state.
 */
data class VerifierQueueUiState(
    val items: List<QueueItemDto> = emptyList(),
    val loading: Boolean = false,
    /** Raw RFC3339 instant of the last completed fetch, rendered with the shared formatter. */
    val loadedAt: String? = null,
    val error: UiText? = null,
) {
    val hasLoadedOnce: Boolean get() = loadedAt != null
}

/**
 * Owns the verifier's work queue so [ke.co.baharilink.baharimrv.ui.verification.VerificationScreen]
 * no longer has to double as the queue.
 *
 * The server does the assignment filtering: `GET /api/v1/verification-requests` returns only requests
 * where `verifier_id` is the signed-in caller and the status is still `requested` or `in_review`. This
 * client adds no filter of its own and invents no rows — an empty response is shown as an empty queue.
 */
@HiltViewModel
class VerifierQueueViewModel @Inject constructor(
    private val repository: ProjectRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(VerifierQueueUiState())
    val state = _state.asStateFlow()

    init {
        load()
    }

    /** A second tap while a read is in flight is ignored rather than queued behind the first. */
    fun refresh() {
        if (_state.value.loading) return
        load()
    }

    private fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val items = sortedVerifierQueue(repository.verificationQueue().items)
                _state.update {
                    it.copy(items = items, loading = false, loadedAt = Instant.now().toString(), error = null)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // The previous read stays visible but is labelled out of date by the screen.
                _state.update { it.copy(loading = false, error = error.verificationErrorText()) }
            }
        }
    }
}
