package ke.co.baharilink.baharimrv.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import ke.co.baharilink.baharimrv.data.remote.MarkNotificationsReadRequest
import ke.co.baharilink.baharimrv.data.remote.MarkNotificationsReadResponse
import ke.co.baharilink.baharimrv.data.remote.NotificationsResponse
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.CopyFailure

/**
 * The in-app alert feed. Read-mostly and deliberately uncached: a notification replayed from
 * device storage would claim an unread state the server has already moved on from, and the badge
 * is only honest when it is the count the server answered with.
 *
 * Errors are not swallowed here. The surface turns them into copy with `readableMessageText()`,
 * which keeps the offline sentence translatable the way the other remote screens do.
 */
@Singleton
class NotificationRepository @Inject constructor(private val api: BahariMrvApi) {
    /** The server clamps `limit` into 1..100 and silently uses 20 outside that window. */
    suspend fun feed(limit: Int = DEFAULT_LIMIT): NotificationsResponse =
        api.listNotifications(limit.coerceIn(MIN_LIMIT, MAX_LIMIT))

    /**
     * Badge-only read. The feed response carries the unread count beside the rows, so the home
     * screen asks for a single row rather than paying for a page of bodies it never displays.
     */
    suspend fun unreadCount(): Int = api.listNotifications(MIN_LIMIT).unread

    /** Ids are sent trimmed; an empty list would answer 422, so it is refused before the call. */
    suspend fun markRead(ids: List<String>): MarkNotificationsReadResponse {
        val cleaned = ids.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) throw CopyFailure(UiText(R.string.repo_err_notification_ids_required))
        return api.markNotificationsRead(MarkNotificationsReadRequest(ids = cleaned))
    }

    suspend fun markAllRead(): MarkNotificationsReadResponse =
        api.markNotificationsRead(MarkNotificationsReadRequest(all = true))

    companion object {
        const val DEFAULT_LIMIT = 20
        private const val MIN_LIMIT = 1
        private const val MAX_LIMIT = 100
    }
}
