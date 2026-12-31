package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The notice is the "say so on screen" half of item 18's claim step, so the copy it names and the counts
 * it carries are the contract: an ordinary sign-in has to stay silent, and a recovery has to say which
 * of the two tables moved even when only one did.
 */
class CacheClaimTest {
    @Test fun ordinarySignInStaysSilent() {
        val claim = CacheClaim(0, 0)
        assertNull(claim.notice())
        assertEquals(0, claim.total)
    }

    @Test fun noticeCarriesBothCountsInOrder() {
        val notice = CacheClaim(3, 1).notice()
        assertEquals(R.string.mon_msg_orphans_claimed, notice?.id)
        assertEquals(listOf<Any>(3, 1), notice?.args)
        assertEquals(4, CacheClaim(3, 1).total)
    }

    @Test fun evidenceRecoveredWithoutARecordIsStillSaid() {
        val notice = CacheClaim(0, 2).notice()
        assertEquals(listOf<Any>(0, 2), notice?.args)
        assertEquals(2, CacheClaim(0, 2).total)
    }
}
