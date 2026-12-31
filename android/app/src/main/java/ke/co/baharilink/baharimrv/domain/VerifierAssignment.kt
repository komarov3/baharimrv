package ke.co.baharilink.baharimrv.domain

import androidx.annotation.StringRes
import java.util.UUID
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText

/**
 * Guards for submitting an activity to an independent verifier.
 *
 * `POST /api/v1/activities/{id}/submit-verification` looks the verifier up by primary key and, on
 * Postgres, a value that is not a UUID raises a database error rather than a rejection — the client
 * would see a bare 500. Shape-checking here turns that into a field message, and nothing about the
 * verifier's identity or independence is decided on the handset: the server still refuses a verifier
 * who is not `independent_verifier`, is not active, or is the project's own manager.
 */
private val UUID_PATTERN =
    Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

fun isUuidShape(value: String): Boolean {
    val trimmed = value.trim()
    return trimmed.matches(UUID_PATTERN) && runCatching { UUID.fromString(trimmed) }.isSuccess
}

/** Field-keyed so the sheet can mark the offending row rather than only raise a banner. */
fun validateVerifierAssignment(activityId: String, verifierId: String): Map<String, UiText> {
    val errors = linkedMapOf<String, UiText>()
    if (activityId.isBlank()) errors["activityId"] = UiText(R.string.repo_err_activity_id_required)
    if (verifierId.isBlank()) {
        errors["verifierId"] = UiText(R.string.assign_err_verifier_required)
    } else if (!isUuidShape(verifierId)) {
        errors["verifierId"] = UiText(R.string.assign_err_verifier_uuid)
    }
    return errors
}

/**
 * What the platform does with the answer. Assigning a verifier opens one request against the
 * activity; it does not move the activity's own status, which `Complete` already set and the
 * verifier's decision is what changes. Stating that here is the difference between a submitted
 * claim and a verified one.
 */
fun verificationEffectNoteRes(): Int = R.string.assign_note_effect

/**
 * The line shown after the server answers. `Assign` returns the request it now holds, so a row the
 * verifier has already taken up is named as such instead of being reported as freshly opened: one
 * activity holds at most one open request, and a repeat tap on the same verifier keeps that row.
 */
@StringRes
fun verificationRequestStateNoteRes(status: String): Int = when (status.trim().lowercase()) {
    "in_review" -> R.string.assign_existing_open
    else -> R.string.assign_done
}
