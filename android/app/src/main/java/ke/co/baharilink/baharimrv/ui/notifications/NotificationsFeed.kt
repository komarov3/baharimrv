package ke.co.baharilink.baharimrv.ui.notifications

import androidx.annotation.DrawableRes
import com.google.gson.JsonParser
import java.time.Instant
import java.time.OffsetDateTime
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.MarkNotificationsReadResponse
import ke.co.baharilink.baharimrv.data.remote.NotificationDto
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import ke.co.baharilink.baharimrv.ui.components.groupThousands

/*
 * The one definition of what a feed row means, kept out of the composable so the rules can be
 * tested and the Home badge can reuse them.
 *
 * Everything is computed from what `GET /api/v1/notifications` returns. The server's `title` and
 * `body` are English prose it wrote, so they display as they arrived; the localised label here names
 * the *kind* of event, which is the part this app owns. A type the app has never seen still renders —
 * as a generic entry — because hiding an alert is worse than labelling it loosely.
 */

/** The machine types the notification service writes. Anything else is [NotificationKind.Other]. */
internal enum class NotificationKind(val type: String) {
    PlantingAnchored("planting_anchored"),
    VerificationDecision("verification_decision"),
    RestorationClaim("restoration_claim"),
    RestorationMatched("restoration_matched"),
    CertificateIssued("certificate_issued"),

    /** Written by the provenance service when an admin retracts an anchored claim. */
    AnchorRevoked("anchor_revoked"),

    /** Unknown to this build, and shown anyway. Never a dropped row. */
    Other(""),
    ;
}

/** Exact, case-sensitive match: the server writes these literals, not display text. */
internal fun notificationKind(item: NotificationDto): NotificationKind =
    NotificationKind.entries.firstOrNull { it.type.isNotEmpty() && it.type == item.type } ?: NotificationKind.Other

/**
 * How a row is drawn and announced: the glyph, the localised kind label, and the pill tone.
 * [label] is [UiText] because these rules are pure JVM logic that the surface resolves, so switching
 * language re-renders the label instead of leaving English baked into state.
 */
internal data class NotificationPresentation(
    @DrawableRes val iconRes: Int,
    val label: UiText,
    val tone: ChipTone,
)

/**
 * A decision row carries the verdict in `data.decision`, so the pill can say *approved* rather than
 * the blander "verification decision". An absent or unreadable decision falls back to the kind label,
 * and a rejection is never softened.
 */
internal fun notificationPresentation(item: NotificationDto): NotificationPresentation = when (notificationKind(item)) {
    NotificationKind.PlantingAnchored ->
        NotificationPresentation(R.drawable.ic_leaf, UiText(R.string.notif_type_planting_anchored), ChipTone.POSITIVE)

    NotificationKind.VerificationDecision -> when (notificationDataField(item, "decision")) {
        "approved" ->
            NotificationPresentation(R.drawable.ic_check, UiText(R.string.notif_type_verification_approved), ChipTone.POSITIVE)

        "rejected" ->
            NotificationPresentation(R.drawable.ic_check, UiText(R.string.notif_type_verification_rejected), ChipTone.ERROR)

        "corrections_requested" -> NotificationPresentation(
            R.drawable.ic_check,
            UiText(R.string.notif_type_verification_corrections),
            ChipTone.WARNING,
        )

        else -> NotificationPresentation(
            R.drawable.ic_check,
            UiText(R.string.notif_type_verification_decision),
            ChipTone.NEUTRAL,
        )
    }

    NotificationKind.RestorationClaim ->
        NotificationPresentation(R.drawable.ic_boat, UiText(R.string.notif_type_restoration_claim), ChipTone.WARNING)

    NotificationKind.RestorationMatched ->
        NotificationPresentation(R.drawable.ic_arr, UiText(R.string.notif_type_restoration_matched), ChipTone.POSITIVE)

    NotificationKind.CertificateIssued ->
        NotificationPresentation(R.drawable.ic_co2, UiText(R.string.notif_type_certificate_issued), ChipTone.POSITIVE)

    // The payload says whether the ledger was told. An unpublished retraction is a warning rather
    // than an error: the claim is dead here and still reads as intact everywhere else.
    NotificationKind.AnchorRevoked -> when (notificationDataField(item, "revocationState")) {
        "unpublished" -> NotificationPresentation(
            R.drawable.ic_bell, UiText(R.string.notif_type_anchor_revoked_unpublished), ChipTone.WARNING,
        )

        else -> NotificationPresentation(
            R.drawable.ic_bell, UiText(R.string.notif_type_anchor_revoked), ChipTone.ERROR,
        )
    }

    NotificationKind.Other ->
        NotificationPresentation(R.drawable.ic_bell, UiText(R.string.notif_type_general), ChipTone.NEUTRAL)
}

/**
 * One key out of the row's `data` payload. The column is a JSON document the producing service
 * marshalled into a string, and it is `omitempty` on the wire, so a missing or malformed payload
 * reads as "no value" rather than throwing a row off the screen.
 */
internal fun notificationDataField(item: NotificationDto, key: String): String? {
    val raw = item.data?.trim().orEmpty()
    if (raw.isEmpty()) return null
    return runCatching {
        val parsed = JsonParser.parseString(raw)
        if (!parsed.isJsonObject) return@runCatching null
        val element = parsed.asJsonObject.get(key) ?: return@runCatching null
        if (element.isJsonNull) null else element.asString.trim().takeIf { it.isNotEmpty() }
    }.getOrNull()
}

/** The activity this row is about, when the server named one. Drives the row's deep link. */
internal fun notificationActivityId(item: NotificationDto): String? = notificationDataField(item, "activityId")

/** RFC3339 as sent; null when absent or unreadable, so an odd row sinks rather than vanishing. */
internal fun notificationEpochMs(value: String?): Long? {
    if (value.isNullOrBlank()) return null
    val trimmed = value.trim()
    return runCatching { OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { Instant.parse(trimmed).toEpochMilli() }.getOrNull()
}

/**
 * Newest first — the order `ListForUser` asks the database for, applied again here so a reordered
 * response still reads newest-first. Rows whose timestamp cannot be parsed sink to the end in the
 * server's own order instead of being dropped.
 */
internal fun sortedFeed(items: List<NotificationDto>): List<NotificationDto> {
    val comparator = Comparator<NotificationDto> { left, right ->
        val a = notificationEpochMs(left.createdAt)
        val b = notificationEpochMs(right.createdAt)
        when {
            a == null && b == null -> 0
            a == null -> 1
            b == null -> -1
            else -> b.compareTo(a)
        }
    }
    return items.sortedWith(comparator)
}

/**
 * The server counts `unread` over every row it holds for this user, not the page this response
 * returned, so its number is the authority. When a mark-read answer omits the count, the badge moves
 * by the ids the server actually accepted — `marked` is short when a row was already read or belongs
 * to somebody else — and never below zero.
 */
internal fun unreadAfterMarkRead(current: Int, response: MarkNotificationsReadResponse, requested: Int): Int {
    response.unread?.let { return it.coerceAtLeast(0) }
    val accepted = (response.marked?.size ?: requested).coerceAtMost(requested).coerceAtLeast(0)
    return (current - accepted).coerceAtLeast(0)
}

/**
 * Marking everything answers `{"updated":n}` with no unread count at all. That write cleared every
 * unread row the caller owns, so the badge goes to zero; a response that named no count leaves the
 * last known number alone rather than inventing one.
 */
internal fun unreadAfterMarkAll(current: Int, response: MarkNotificationsReadResponse): Int =
    if (response.updated != null) 0 else current

/** The same rows with one id acknowledged, so a tap clears its own marker before the write lands. */
internal fun markReadLocally(items: List<NotificationDto>, id: String): List<NotificationDto> =
    items.map { if (it.id == id) it.copy(isRead = true) else it }

/** The same rows with every marker cleared, mirroring `{"all":true}`. */
internal fun markAllReadLocally(items: List<NotificationDto>): List<NotificationDto> =
    items.map { if (it.isRead) it else it.copy(isRead = true) }

/**
 * The app-bar subtitle: how many rows this page carries and how many of the server's rows are still
 * unacknowledged. [shown] is capped by the server's `limit`, so the unread number can legitimately be
 * larger than it. An empty feed is said as empty, and a read that never completed is not reported as
 * "all caught up".
 */
internal fun feedSubtitle(unread: Int, shown: Int, loaded: Boolean): UiText = when {
    !loaded -> UiText(R.string.notif_subtitle_loading)
    shown <= 0 -> UiText(R.string.notif_subtitle_empty)
    unread <= 0 -> UiText(R.string.notif_subtitle_clear, listOf(g(shown)))
    else -> UiText(R.string.notif_subtitle_unread, listOf(g(unread), g(shown)))
}

/** The count drawn over the Home bell. Null at zero: a badge that reads "0" is noise on a small bar. */
internal fun homeUnreadBadge(unread: Int): UiText? =
    if (unread > 0) UiText(R.string.notif_badge_count, listOf(g(unread))) else null

/**
 * What TalkBack says for the Home bell. The count belongs in the announcement because the number is
 * ink drawn over the glyph, which a screen reader cannot read on its own.
 */
internal fun homeBellDescription(unread: Int): UiText =
    if (unread > 0) UiText(R.string.home_notif_cd_unread, listOf(g(unread))) else UiText(R.string.home_notif_cd_all_read)

/** The row's read-state sentence, merged into the row's own accessibility node. */
internal fun rowStateDescription(read: Boolean): UiText =
    UiText(if (read) R.string.notif_state_read else R.string.notif_state_unread)

private fun g(value: Int): String = groupThousands(value.toString())
