package ke.co.baharilink.baharimrv.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserRoleTest {
    @Test
    fun everyCanonicalServerCodeMapsToItsRole() {
        // Mirrors backend/internal/models/models.go. A typo here silently degrades a real account.
        assertEquals(UserRole.Manager, roleFromCode("project_manager"))
        assertEquals(UserRole.Monitor, roleFromCode("field_monitor"))
        assertEquals(UserRole.Verifier, roleFromCode("independent_verifier"))
        assertEquals(UserRole.Buyer, roleFromCode("carbon_buyer"))
        assertEquals(UserRole.Finance, roleFromCode("finance_operator"))
        assertEquals(UserRole.Admin, roleFromCode("platform_administrator"))
    }

    @Test
    fun anythingTheServerDoesNotIssueIsUnknown() {
        assertEquals(UserRole.Unknown, roleFromCode(null))
        assertEquals(UserRole.Unknown, roleFromCode(""))
        assertEquals(UserRole.Unknown, roleFromCode("   "))
        assertEquals(UserRole.Unknown, roleFromCode("buyer"))
        assertEquals(UserRole.Unknown, roleFromCode("officer"))
        assertEquals(UserRole.Unknown, roleFromCode("admin"))
    }

    @Test
    fun matchingIgnoresCaseAndSurroundingWhitespace() {
        assertEquals(UserRole.Buyer, roleFromCode("  CARBON_BUYER "))
        assertEquals(UserRole.Verifier, roleFromCode("Independent_Verifier"))
    }

    @Test
    fun onlyManagerAndAdminMayCreateProjects() {
        listOf(UserRole.Manager, UserRole.Admin).forEach {
            assertTrue("$it", capabilitiesFor(it).canCreateProjects)
        }
        listOf(UserRole.Monitor, UserRole.Verifier, UserRole.Buyer, UserRole.Finance, UserRole.Unknown).forEach {
            assertFalse("$it", capabilitiesFor(it).canCreateProjects)
        }
    }

    @Test
    fun captureIsOfferedToTheRolesTheServerAcceptsItFrom() {
        // monitoring.go allows admin and manager outright, and a monitor whose plot is assigned.
        listOf(UserRole.Manager, UserRole.Admin, UserRole.Monitor).forEach {
            assertTrue("$it", capabilitiesFor(it).canCapture)
        }
        listOf(UserRole.Verifier, UserRole.Buyer, UserRole.Finance, UserRole.Unknown).forEach {
            assertFalse("$it", capabilitiesFor(it).canCapture)
        }
    }

    @Test
    fun anUnknownRoleGetsNoCapabilityAtAll() {
        // A session that has not hydrated must not inherit the old field_monitor default.
        val caps = capabilitiesFor(UserRole.Unknown)
        assertFalse(caps.canCreateProjects)
        assertFalse(caps.canCapture)
        assertFalse(caps.canManageBatches)
        assertFalse(caps.canBuy)
        assertFalse(caps.canVerify)
    }

    @Test
    fun sellingAndBuyingBelongToDifferentRoles() {
        assertTrue(capabilitiesFor(UserRole.Manager).canManageBatches)
        assertTrue(capabilitiesFor(UserRole.Admin).canManageBatches)
        assertFalse(capabilitiesFor(UserRole.Buyer).canManageBatches)
        assertTrue(capabilitiesFor(UserRole.Buyer).canBuy)
        assertFalse(capabilitiesFor(UserRole.Manager).canBuy)
    }

    @Test
    fun sessionMetadataDerivesRoleAndCapabilitiesFromItsStoredCode() {
        val buyer = SessionMetadata(issuer = "iss", subject = "sub", role = "carbon_buyer")
        assertEquals(UserRole.Buyer, buyer.userRole)
        assertTrue(buyer.capabilities.canBuy)
        assertFalse(buyer.capabilities.canCapture)
    }

    @Test
    fun anEmptyStoredRoleIsNotTreatedAsAMonitor() {
        val fresh = SessionMetadata(issuer = "iss", subject = "sub")
        assertEquals(UserRole.Unknown, fresh.userRole)
        assertFalse(fresh.capabilities.canCapture)
    }
}
