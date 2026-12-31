package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText

/**
 * What the first account to sign in on a handset took over from the unowned cache.
 *
 * The v2 to v3 migration tags pre-upgrade rows with `UNOWNED_USER_ID` because a migration has no auth
 * context, and `scoped()` cannot show such a row to anybody: a capture recorded before the upgrade sits
 * in the database unreachable, unsyncable, and invisible to the person who made it. Claiming it is the
 * only way that work ever reaches the ledger.
 *
 * A claim is device-local bookkeeping, not a rewrite of history. `userId` names neither record content
 * nor either content commitment, so a retagged record keeps the fingerprint the server already stores,
 * and the server's own attribution comes from the token that uploaded it (`MonitorID: userID` in
 * `backend/internal/mrv/monitoring.go`) rather than from this column. A claim made by the wrong person
 * therefore exposes cached work on that handset; it cannot move a published record to a new author.
 *
 * Rows move whole rather than by capture time, because nothing in a pre-v3 row names its author: a
 * partial guess would split a record from the evidence rows that join on the owner matching in both
 * tables. Media needs nothing moved — it lives in `filesDir/evidence/<recordClientId>`, keyed by the
 * record id, which the claim does not change.
 */
data class CacheClaim(val records: Int, val evidenceFiles: Int) {
    val total: Int = records + evidenceFiles

    /** Null when nothing was orphaned, so an ordinary sign-in stays silent. */
    fun notice(): UiText? =
        if (total == 0) null else UiText(R.string.mon_msg_orphans_claimed, listOf(records, evidenceFiles))
}
