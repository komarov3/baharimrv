package ke.co.baharilink.baharimrv.ui.notifications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import javax.inject.Inject
import ke.co.baharilink.baharimrv.data.remote.NotificationDto
import ke.co.baharilink.baharimrv.data.repository.NotificationRepository
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.readableMessageText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The feed plus how far the last read got. Row meaning lives in [NotificationsFeed] so this screen and
 * the Home badge describe the same rows the same way. `loadedAt` is this device's clock when the
 * response arrived — it labels the freshness of the read, not any server state.
 */
data class NotificationsUiState(
    val items: List<NotificationDto> = emptyList(),
    val unread: Int = 0,
    val loading: Boolean = false,
    val loadedAt: String? = null,
    val error: UiText? = null,

    /** Set while a single row's mark-read write is in flight, so that row can show it is working. */
    val markingId: String? = null,
    val markingAll: Boolean = false,
) {
    val hasLoadedOnce: Boolean get() = loadedAt != null

    /** True when anything on screen is unacknowledged, including before the server's count lands. */
    val hasUnread: Boolean get() = unread > 0 || items.any { !it.isRead }
}

/**
 * Owns the in-app alert feed for [NotificationsScreen].
 *
 * The server does the scoping: `GET /api/v1/notifications` returns only rows whose `user_id` is the
 * signed-in caller, newest first, and `POST /api/v1/notifications/read` skips ids that are not the
 * caller's or are already read. This client therefore adds no filter of its own, invents no rows, and
 * treats a short `marked` list as an ordinary answer rather than a failure.
 */
@HiltViewModel
class NotificationsViewModel @Inject constructor(
    private val repository: NotificationRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(NotificationsUiState())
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
                val page = repository.feed()
                _state.update {
                    it.copy(
                        items = sortedFeed(page.items),
                        unread = page.unread,
                        loading = false,
                        loadedAt = Instant.now().toString(),
                        error = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // The previous page stays visible, labelled out of date by the subtitle.
                _state.update { it.copy(loading = false, error = error.readableMessageText()) }
            }
        }
    }

    /**
     * Acknowledges one row. The marker clears locally first so the tap has an immediate effect, then
     * the server's own unread count replaces the guess. A failed write puts the marker back: a row the
     * server still counts as unread must not go on looking read.
     */
    fun markRead(item: NotificationDto) {
        if (item.isRead || _state.value.markingId == item.id) return
        val rows = _state.value.items
        _state.update { it.copy(items = markReadLocally(it.items, item.id), markingId = item.id) }
        viewModelScope.launch {
            try {
                val response = repository.markRead(listOf(item.id))
                _state.update {
                    it.copy(unread = unreadAfterMarkRead(it.unread, response, requested = 1), markingId = null)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(items = rows, markingId = null, error = error.readableMessageText()) }
            }
        }
    }

    /** `{"all":true}`: one write for the whole feed, which is what a field connection needs. */
    fun markAllRead() {
        val current = _state.value
        if (current.markingAll || current.loading || !current.hasUnread) return
        val rows = current.items
        _state.update { it.copy(items = markAllReadLocally(it.items), unread = 0, markingAll = true, error = null) }
        viewModelScope.launch {
            try {
                val response = repository.markAllRead()
                _state.update { it.copy(unread = unreadAfterMarkAll(it.unread, response), markingAll = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update {
                    it.copy(items = rows, unread = current.unread, markingAll = false, error = error.readableMessageText())
                }
            }
        }
    }
}
