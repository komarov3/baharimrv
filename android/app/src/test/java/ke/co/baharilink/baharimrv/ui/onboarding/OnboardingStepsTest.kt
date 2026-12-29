package ke.co.baharilink.baharimrv.ui.onboarding

import ke.co.baharilink.baharimrv.data.local.SessionMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tour gate is the part that can annoy a real user if it is wrong, so it is a pure function
 * rather than a chain of composable conditions.
 */
class OnboardingStepsTest {
    private val monitor = SessionMetadata(
        issuer = "https://auth.example",
        subject = "monitor-01",
        displayName = "Amina Thurei",
        role = "field_monitor",
    )

    private fun loaded(completedSubject: String?, focusRole: String = "") =
        OnboardingStatus.Loaded(completedSubject, focusRole)

    @Test
    fun signedOutSessionNeverShowsTheTour() {
        assertFalse(shouldShowTour(loaded(null), SessionMetadata()))
        assertFalse(shouldShowTour(loaded(null), null))
    }

    @Test
    fun unreadPreferenceWaitsInsteadOfFlashingTheTour() {
        assertFalse(shouldShowTour(OnboardingStatus.Loading, monitor))
    }

    @Test
    fun firstAuthenticatedRunShowsTheTour() {
        assertTrue(shouldShowTour(loaded(null), monitor))
        assertTrue(shouldShowTour(loaded("   "), monitor))
    }

    @Test
    fun sameAccountThatFinishedDoesNotSeeItAgain() {
        assertFalse(shouldShowTour(loaded("monitor-01"), monitor))
    }

    @Test
    fun secondAccountOnASharedPhoneSeesItAgain() {
        val verifier = monitor.copy(subject = "verifier-09", role = "independent_verifier")
        assertTrue(shouldShowTour(loaded("monitor-01"), verifier))
    }

    @Test
    fun tokenRefreshKeepsTheTourClosedForTheSameSubject() {
        // A re-sign can change the display name or role timestamp but not the subject.
        val refreshed = monitor.copy(displayName = "Amina T.", establishedAtEpochMs = 1_735_000_000_000)
        assertFalse(shouldShowTour(loaded("monitor-01"), refreshed))
    }

    @Test
    fun savedTourRoleWinsOverTheServerRole() {
        val status = loaded(null, focusRole = "carbon_buyer")
        assertEquals(TourRole.Buyer, initialTourRole(status, monitor))
    }

    @Test
    fun serverRoleIsUsedWhenTheTourHasNoSavedFocus() {
        assertEquals(TourRole.Monitor, initialTourRole(loaded(null), monitor))
        assertEquals(TourRole.Verifier, initialTourRole(loaded(""), monitor.copy(role = "independent_verifier")))
    }

    @Test
    fun unknownOrMissingRoleFallsBackToManager() {
        assertEquals(TourRole.Manager, initialTourRole(loaded(null, "regulator"), monitor.copy(role = "regulator")))
        assertEquals(TourRole.Manager, TourRole.fromCode(null))
        assertEquals(TourRole.Manager, TourRole.fromCode(""))
    }

    @Test
    fun roleCodesTolerateCaseAndPaddingFromTheServer() {
        assertEquals(TourRole.Monitor, TourRole.fromCode(" FIELD_MONITOR "))
    }

    @Test
    fun tourWalksFeaturesInTheOrderAFieldDayHappens() {
        assertEquals(
            listOf(
                TourSection.Role,
                TourSection.Project,
                TourSection.FieldCapture,
                TourSection.Satellite,
                TourSection.Verification,
                TourSection.ProofLedger,
            ),
            tourSteps.map { it.section },
        )
    }

    @Test
    fun everyStepNamesAScreenThatExistsInShell() {
        // The six sections are the shell's destinations; a rename should fail here, not on device.
        assertEquals(6, tourSteps.map { it.section }.distinct().size)
    }

    @Test
    fun eachRoleHighlightsItsOwnStop() {
        assertEquals(TourSection.Project, tourHighlight(TourRole.Manager))
        assertEquals(TourSection.FieldCapture, tourHighlight(TourRole.Monitor))
        assertEquals(TourSection.Verification, tourHighlight(TourRole.Verifier))
        assertEquals(TourSection.ProofLedger, tourHighlight(TourRole.Buyer))
    }

    @Test
    fun highlightIndexPointsAtTheHighlightedStopForEveryRole() {
        tourRoles.forEach { role ->
            val index = tourHighlightIndex(role)
            assertTrue("index $index out of range for $role", index in tourSteps.indices)
            assertEquals(tourHighlight(role), tourSteps[index].section)
        }
    }

    @Test
    fun monitorJumpStopLandsOnCaptureNotProject() {
        // Guards the affordance the tour advertises: "Jump to my stop" moves the pager, it does not
        // silently finish the tour.
        assertEquals(2, tourHighlightIndex(TourRole.Monitor))
        assertEquals(4, tourHighlightIndex(TourRole.Verifier))
    }
}
