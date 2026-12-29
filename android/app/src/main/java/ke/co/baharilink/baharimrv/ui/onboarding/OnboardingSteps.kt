package ke.co.baharilink.baharimrv.ui.onboarding

import androidx.annotation.StringRes
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.SessionMetadata

/**
 * Roles offered by the tour. The codes are the same ones [ke.co.baharilink.baharimrv.ui.auth.AuthScreen]
 * sends at registration, so a returning account lands on the step its server role actually uses.
 * Choosing here only changes what the tour highlights — it never grants or removes permissions.
 */
enum class TourRole(
    val code: String,
    @StringRes val labelRes: Int,
    @StringRes val blurbRes: Int,
    @StringRes val landingLabelRes: Int,
) {
    Monitor(
        code = "field_monitor",
        labelRes = R.string.onboarding_role_monitor,
        blurbRes = R.string.onboarding_role_monitor_detail,
        landingLabelRes = R.string.onboarding_finish_monitor,
    ),
    Manager(
        code = "project_manager",
        labelRes = R.string.onboarding_role_manager,
        blurbRes = R.string.onboarding_role_manager_detail,
        landingLabelRes = R.string.onboarding_finish_manager,
    ),
    Verifier(
        code = "independent_verifier",
        labelRes = R.string.onboarding_role_verifier,
        blurbRes = R.string.onboarding_role_verifier_detail,
        landingLabelRes = R.string.onboarding_finish_verifier,
    ),
    Buyer(
        code = "carbon_buyer",
        labelRes = R.string.onboarding_role_buyer,
        blurbRes = R.string.onboarding_role_buyer_detail,
        landingLabelRes = R.string.onboarding_finish_buyer,
    );

    companion object {
        /** Falls back to the manager view for unknown or missing server roles. */
        fun fromCode(code: String?): TourRole = entries.firstOrNull { it.code == code?.trim()?.lowercase() } ?: Manager
    }
}

/** Display order of the role picker. */
val tourRoles: List<TourRole> = listOf(TourRole.Manager, TourRole.Monitor, TourRole.Verifier, TourRole.Buyer)

enum class TourSection { Role, Project, FieldCapture, Satellite, Verification, ProofLedger }

data class TourStep(
    val section: TourSection,
    @StringRes val eyebrowRes: Int,
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int,
    @StringRes val hintRes: Int,
)

/**
 * The six stops of the walkthrough, in the order a first field day actually happens:
 * pick a role, open a project, capture evidence offline, read the satellite context,
 * face a verification decision, then follow the anchored record.
 */
val tourSteps: List<TourStep> = listOf(
    TourStep(
        section = TourSection.Role,
        eyebrowRes = R.string.onboarding_step_role_eyebrow,
        titleRes = R.string.onboarding_step_role_title,
        bodyRes = R.string.onboarding_step_role_body,
        hintRes = R.string.onboarding_step_role_hint,
    ),
    TourStep(
        section = TourSection.Project,
        eyebrowRes = R.string.onboarding_step_project_eyebrow,
        titleRes = R.string.onboarding_step_project_title,
        bodyRes = R.string.onboarding_step_project_body,
        hintRes = R.string.onboarding_step_project_hint,
    ),
    TourStep(
        section = TourSection.FieldCapture,
        eyebrowRes = R.string.onboarding_step_capture_eyebrow,
        titleRes = R.string.onboarding_step_capture_title,
        bodyRes = R.string.onboarding_step_capture_body,
        hintRes = R.string.onboarding_step_capture_hint,
    ),
    TourStep(
        section = TourSection.Satellite,
        eyebrowRes = R.string.onboarding_step_satellite_eyebrow,
        titleRes = R.string.onboarding_step_satellite_title,
        bodyRes = R.string.onboarding_step_satellite_body,
        hintRes = R.string.onboarding_step_satellite_hint,
    ),
    TourStep(
        section = TourSection.Verification,
        eyebrowRes = R.string.onboarding_step_verification_eyebrow,
        titleRes = R.string.onboarding_step_verification_title,
        bodyRes = R.string.onboarding_step_verification_body,
        hintRes = R.string.onboarding_step_verification_hint,
    ),
    TourStep(
        section = TourSection.ProofLedger,
        eyebrowRes = R.string.onboarding_step_ledger_eyebrow,
        titleRes = R.string.onboarding_step_ledger_title,
        bodyRes = R.string.onboarding_step_ledger_body,
        hintRes = R.string.onboarding_step_ledger_hint,
    ),
)

sealed interface OnboardingStatus {
    /** The stored preference has not been read from disk yet. */
    data object Loading : OnboardingStatus

    /**
     * @param completedSubject account subject that already finished the tour, or null if nobody has.
     * @param focusRole last role chosen in the tour, used to preselect the picker.
     */
    data class Loaded(val completedSubject: String?, val focusRole: String) : OnboardingStatus
}

/**
 * Decides whether the tour stands between the session and the app shell.
 *
 * A session that is still restoring, or a preference read that has not landed, must not flash the
 * tour in front of a returning user — both answer "not yet" rather than "show it".
 */
fun shouldShowTour(status: OnboardingStatus, session: SessionMetadata?): Boolean {
    if (session?.isAuthenticated != true) return false
    if (status is OnboardingStatus.Loading) return false
    val completed = (status as OnboardingStatus.Loaded).completedSubject
    return completed.isNullOrBlank() || completed != session.subject
}

/** Which role the picker starts on: the saved tour choice first, then the account's server role. */
fun initialTourRole(status: OnboardingStatus, session: SessionMetadata?): TourRole {
    val stored = (status as? OnboardingStatus.Loaded)?.focusRole
    return tourRoles.firstOrNull { it.code == stored } ?: TourRole.fromCode(session?.role)
}

/**
 * The stop that carries the most weight for a role. Marking it tells the user the tour was read
 * against their account instead of being the same slideshow for everyone; it changes emphasis and
 * the landing screen only, never which pages exist.
 */
fun tourHighlight(role: TourRole): TourSection = when (role) {
    TourRole.Manager -> TourSection.Project
    TourRole.Monitor -> TourSection.FieldCapture
    TourRole.Verifier -> TourSection.Verification
    TourRole.Buyer -> TourSection.ProofLedger
}

/** Index of the page a role's highlighted stop occupies, used by "Jump to my stop". */
fun tourHighlightIndex(role: TourRole): Int =
    tourSteps.indexOfFirst { it.section == tourHighlight(role) }.coerceAtLeast(0)

