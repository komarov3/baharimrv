package ke.co.baharilink.baharimrv.ui.notifications

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.MarkNotificationsReadResponse
import ke.co.baharilink.baharimrv.data.remote.NotificationDto
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.ChipTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules behind the alert feed, kept away from the composable: the server's ordering, which label a
 * row's type earns, what the unread badge is allowed to claim, and when a row may deep link.
 *
 * Expectations are written against the resource the rule picks together with the arguments it passes,
 * because the sentences themselves live in `res/values/strings.xml` and `res/values-sw/strings.xml` and
 * are covered for parity by LocalisationParityTest.
 */
class NotificationsFeedTest {
    private fun row(
        id: String,
        type: String = "verification_decision",
        createdAt: String? = "2026-12-20T09:00:00Z",
        data: String? = null,
        read: Boolean = false,
    ) = NotificationDto(
        id = id,
        userId = "usr-7",
        title = "Title $id",
        body = "Body $id",
        type = type,
        data = data,
        isRead = read,
        createdAt = createdAt,
    )

    @Test
    fun newestRowFirstKeepsTheOrderTheServerSelected() {
        val rows = listOf(
            row("older", createdAt = "2026-12-01T08:00:00Z"),
            row("newest", createdAt = "2026-12-31T12:00:00Z"),
            row("middle", createdAt = "2026-12-15T12:00:00Z"),
        )
        assertEquals(listOf("newest", "middle", "older"), sortedFeed(rows).map { it.id })
    }

    @Test
    fun anUnreadableTimestampSinksToTheEndInsteadOfHidingTheRow() {
        val rows = listOf(
            row("broken", createdAt = "not-an-instant"),
            row("good", createdAt = "2026-12-01T08:00:00Z"),
            row("absent", createdAt = null),
            row("alsoBroken", createdAt = "   "),
        )
        val sorted = sortedFeed(rows)
        assertEquals(rows.size, sorted.size)
        assertEquals("good", sorted.first().id)
        // The undated rows keep the order they arrived in rather than being shuffled or dropped.
        assertEquals(listOf("broken", "absent", "alsoBroken"), sorted.drop(1).map { it.id })
    }

    @Test
    fun everyTypeTheServiceWritesHasItsOwnLabelAndAnUnknownOneDoesNot() {
        assertEquals(
            listOf(
                R.string.notif_type_planting_anchored,
                R.string.notif_type_verification_decision,
                R.string.notif_type_restoration_claim,
                R.string.notif_type_restoration_matched,
                R.string.notif_type_certificate_issued,
                R.string.notif_type_anchor_revoked,
            ),
            listOf(
                notificationPresentation(row("a", "planting_anchored")).label.id,
                notificationPresentation(row("b", "verification_decision")).label.id,
                notificationPresentation(row("c", "restoration_claim")).label.id,
                notificationPresentation(row("d", "restoration_matched")).label.id,
                notificationPresentation(row("e", "certificate_issued")).label.id,
                notificationPresentation(row("g", "anchor_revoked", data = """{"revocationState":"published"}""")).label.id,
            ),
        )
        // A type this build has never seen is still a row the user must see, so it is labelled
        // generically rather than hidden.
        val unknown = notificationPresentation(row("f", "jahazi_something_new"))
        assertEquals(R.string.notif_type_general, unknown.label.id)
        assertEquals(R.drawable.ic_bell, unknown.iconRes)
        assertEquals(ChipTone.NEUTRAL, unknown.tone)
    }

    @Test
    fun anUnpublishedRevocationIsLabelledApartFromOneTheLedgerKnows() {
        val published = notificationPresentation(
            row("a", "anchor_revoked", data = """{"revocationState":"published"}"""),
        )
        assertEquals(R.string.notif_type_anchor_revoked, published.label.id)
        assertEquals(ChipTone.ERROR, published.tone)
        // The anchor object still reads as intact on-chain, so the row must not look settled.
        val local = notificationPresentation(
            row("b", "anchor_revoked", data = """{"revocationState":"unpublished"}"""),
        )
        assertEquals(R.string.notif_type_anchor_revoked_unpublished, local.label.id)
        assertEquals(ChipTone.WARNING, local.tone)
        // A payload that names no state still reports the retraction, never a generic update.
        assertEquals(
            R.string.notif_type_anchor_revoked,
            notificationPresentation(row("c", "anchor_revoked", data = null)).label.id,
        )
    }

    @Test
    fun theVerdictInDataSharpensTheLabelAndAnAbsentVerdictStaysNeutral() {
        assertEquals(
            R.string.notif_type_verification_approved,
            notificationPresentation(row("a", data = """{"activityId":"act-1","decision":"approved"}""")).label.id,
        )
        assertEquals(
            ChipTone.ERROR,
            notificationPresentation(row("b", data = """{"decision":"rejected"}""")).tone,
        )
        assertEquals(
            R.string.notif_type_verification_corrections,
            notificationPresentation(row("c", data = """{"decision":"corrections_requested"}""")).label.id,
        )
        // No decision means no invented verdict: the generic kind label and a neutral tone.
        val bare = notificationPresentation(row("d", data = null))
        assertEquals(R.string.notif_type_verification_decision, bare.label.id)
        assertEquals(ChipTone.NEUTRAL, bare.tone)
    }

    @Test
    fun aMalformedPayloadReadsAsNoValueAndNeverThrows() {
        val odd = listOf(null, "", "   ", "[]", "\"a string\"", "{not json}", """{"activityId":null}""")
        odd.forEach { payload ->
            assertNull("payload $payload", notificationActivityId(row("x", data = payload)))
        }
        assertEquals(
            "act-9",
            notificationActivityId(row("x", data = """{"activityId":" act-9 ","plotCode":"KIG-3"}""")),
        )
    }

    @Test
    fun onlyAPayloadNamingAnActivityOffersADeepLink() {
        // Planting anchors carry a transaction and a project name, but no activity id to open.
        val anchored = row(
            "a",
            type = "planting_anchored",
            data = """{"type":"planting_anchored","species":"Rhizophora","seedlings":"40","txHash":"0x1"}""",
        )
        assertNull(notificationActivityId(anchored))
        assertEquals(
            "act-4",
            notificationActivityId(row("b", data = """{"activityId":"act-4","decision":"approved"}""")),
        )
    }

    @Test
    fun theServersUnreadCountIsTheAuthority() {
        val response = MarkNotificationsReadResponse(marked = listOf("a"), unread = 11)
        // 11 counts every row the server holds, not just the page this device fetched.
        assertEquals(11, unreadAfterMarkRead(current = 3, response = response, requested = 1))
    }

    @Test
    fun aShortMarkedListMovesTheBadgeByWhatWasAcceptedOnly() {
        // The id was already read, or was not this user's: the server skipped it and said so.
        val skipped = MarkNotificationsReadResponse(marked = emptyList<String>(), unread = null)
        assertEquals(3, unreadAfterMarkRead(current = 3, response = skipped, requested = 1))

        val accepted = MarkNotificationsReadResponse(marked = listOf("a", "b"), unread = null)
        assertEquals(1, unreadAfterMarkRead(current = 3, response = accepted, requested = 2))

        // A response that names more ids than were sent cannot drive the badge below zero.
        val nonsense = MarkNotificationsReadResponse(marked = listOf("a", "b", "c"), unread = null)
        assertEquals(2, unreadAfterMarkRead(current = 3, response = nonsense, requested = 1))
        assertEquals(0, unreadAfterMarkRead(current = 1, response = skipped.copy(unread = -4), requested = 1))
    }

    @Test
    fun markingEverythingZeroesTheBadgeAndLeavesItAloneWhenNothingIsNamed() {
        assertEquals(0, unreadAfterMarkAll(current = 6, response = MarkNotificationsReadResponse(updated = 6)))
        // `updated: 0` is still an answer that names the write, so the badge is genuinely clear.
        assertEquals(0, unreadAfterMarkAll(current = 6, response = MarkNotificationsReadResponse(updated = 0)))
        assertEquals(6, unreadAfterMarkAll(current = 6, response = MarkNotificationsReadResponse()))
    }

    @Test
    fun optimisticMarkersTouchOneRowAndLeaveTheOrderAlone() {
        val rows = listOf(row("a", read = true), row("b", read = false), row("c", read = false))
        assertEquals(listOf("a", "b", "c"), markReadLocally(rows, "b").map { it.id })
        assertEquals(listOf(true, true, false), markReadLocally(rows, "b").map { it.isRead })
        assertEquals(listOf(true, true, true), markAllReadLocally(rows).map { it.isRead })
        // Acknowledging a row that is already read changes nothing at all.
        assertEquals(rows, markReadLocally(rows, "a"))
    }

    @Test
    fun theBadgeIsWordedAndSilentAtZero() {
        assertEquals(UiText(R.string.notif_badge_count, listOf("3")), homeUnreadBadge(3))
        assertNull(homeUnreadBadge(0))
        assertEquals(UiText(R.string.home_notif_cd_unread, listOf("1,234")), homeBellDescription(1234))
        assertEquals(UiText(R.string.home_notif_cd_all_read), homeBellDescription(0))
        assertEquals(UiText(R.string.notif_state_unread), rowStateDescription(false))
        assertEquals(UiText(R.string.notif_state_read), rowStateDescription(true))
    }

    @Test
    fun anEmptyOrUnfinishedFeedNeverClaimsEverythingIsRead() {
        assertEquals(UiText(R.string.notif_subtitle_loading), feedSubtitle(unread = 0, shown = 0, loaded = false))
        assertEquals(UiText(R.string.notif_subtitle_empty), feedSubtitle(unread = 0, shown = 0, loaded = true))
        assertEquals(UiText(R.string.notif_subtitle_clear, listOf("4")), feedSubtitle(0, 4, true))
        assertEquals(
            UiText(R.string.notif_subtitle_unread, listOf("2", "9")),
            feedSubtitle(unread = 2, shown = 9, loaded = true),
        )
    }

    @Test
    fun theFeedRowsAreNeverReversedIntoOldestFirst() {
        val rows = listOf(row("old", createdAt = "2025-01-01T00:00:00Z"), row("new", createdAt = "2026-01-01T00:00:00Z"))
        assertEquals(listOf("new", "old"), sortedFeed(rows).map { it.id })
        assertEquals(listOf("new", "old"), sortedFeed(rows.reversed()).map { it.id })
        assertFalse(sortedFeed(rows).isEmpty())
        assertTrue(notificationKind(row("z", type = "planting_anchored")) == NotificationKind.PlantingAnchored)
        assertTrue(notificationKind(row("z", type = "planting_anchoredx")) == NotificationKind.Other)
    }
}
