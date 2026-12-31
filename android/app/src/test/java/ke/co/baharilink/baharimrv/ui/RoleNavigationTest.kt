package ke.co.baharilink.baharimrv.ui

import ke.co.baharilink.baharimrv.data.local.UserRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoleNavigationTest {
    private val allRoles = UserRole.values().toList()

    @Test
    fun everyRoleGetsAtLeastTwoTabsAndNoneIsDuplicated() {
        allRoles.forEach { role ->
            val tabs = tabsFor(role)
            assertTrue("$role has no tabs", tabs.size >= 2)
            assertEquals("$role has a duplicate tab", tabs.size, tabs.toSet().size)
        }
    }

    @Test
    fun noRoleGetsMoreTabsThanTheBarCanHold() {
        // Material's navigation bar degrades past five destinations; the ledger frame uses five.
        allRoles.forEach { role -> assertTrue("$role has ${tabsFor(role).size}", tabsFor(role).size <= 5) }
    }

    @Test
    fun profileIsReachableForEveryRole() {
        allRoles.forEach { role -> assertTrue("$role", tabsFor(role).contains(NavTab.Profile)) }
    }

    @Test
    fun buyerIsNotOfferedTheCaptureOrSellerSurfaces() {
        val tabs = tabsFor(UserRole.Buyer)
        assertFalse(tabs.contains(NavTab.Monitor))
        assertFalse(tabs.contains(NavTab.Credits))
        assertFalse(tabs.contains(NavTab.Projects))
        assertTrue(tabs.contains(NavTab.Marketplace))
    }

    @Test
    fun verifierIsOfferedTheQueueAndNotFieldCapture() {
        val tabs = tabsFor(UserRole.Verifier)
        assertTrue(tabs.contains(NavTab.Review))
        assertFalse(tabs.contains(NavTab.Monitor))
        assertFalse(tabs.contains(NavTab.Marketplace))
    }

    @Test
    fun monitorKeepsItsOwnSubmissionHistoryAndLosesSelling() {
        // SPEC section 4 gives a monitor its own submission history and no credit selling.
        val tabs = tabsFor(UserRole.Monitor)
        assertTrue(tabs.contains(NavTab.History))
        assertTrue(tabs.contains(NavTab.Monitor))
        assertFalse(tabs.contains(NavTab.Credits))
        assertFalse(tabs.contains(NavTab.Marketplace))
    }

    @Test
    fun managerAndAdminShareTheSellerSetAndNeitherGetsTheBuyerOrQueueTab() {
        listOf(UserRole.Manager, UserRole.Admin).forEach { role ->
            val tabs = tabsFor(role)
            assertTrue("$role", tabs.contains(NavTab.Projects))
            assertTrue("$role", tabs.contains(NavTab.Credits))
            assertFalse("$role", tabs.contains(NavTab.Marketplace))
            assertFalse("$role", tabs.contains(NavTab.Review))
        }
    }

    @Test
    fun anUnknownRoleReachesNoTaskSurface() {
        // Before a session hydrates, the shell must not show a workspace it cannot authorise.
        val tabs = tabsFor(UserRole.Unknown)
        assertEquals(listOf(NavTab.Home, NavTab.Profile), tabs)
    }

    @Test
    fun financeOperatorReachesTheFundsSurfaceItIsScopedTo() {
        val tabs = tabsFor(UserRole.Finance)
        assertTrue(tabs.contains(NavTab.Wallet))
        assertFalse(tabs.contains(NavTab.Credits))
    }
}
