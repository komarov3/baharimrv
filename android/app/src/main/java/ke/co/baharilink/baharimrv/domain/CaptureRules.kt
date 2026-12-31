package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.UiText

/**
 * The bounds a capture's geometry has to satisfy, in one file.
 *
 * They mirror `validateCapture` in `backend/internal/mrv/monitoring.go`: latitude +/-90, longitude
 * +/-180, accuracy 0 to 10,000 m. Before this file the queue carried its own copy of those numbers
 * and the form carried none, and the two had drifted: the queue rejected an accuracy of exactly 0
 * that the server accepts, and accepted 50,000 m the server rejects. The second direction is the
 * one that costs something — the record saves, the monitor leaves the plot, and sync marks it a
 * permanent failure with no way to see which box caused it.
 *
 * Two entry points because the form holds text and the queue holds numbers, and the copy that helps
 * each is different: a person standing in a mangrove needs to know which field is wrong, the queue
 * needs the layer-neutral wording it has always used.
 */

const val MIN_ACCURACY_METRES = 0.0
const val MAX_ACCURACY_METRES = 10_000.0

fun latitudeInBounds(value: Double?): Boolean =
    value != null && value.isFinite() && value in -90.0..90.0

fun longitudeInBounds(value: Double?): Boolean =
    value != null && value.isFinite() && value in -180.0..180.0

fun accuracyInBounds(value: Double?): Boolean =
    value != null && value.isFinite() && value in MIN_ACCURACY_METRES..MAX_ACCURACY_METRES

/**
 * The first geometry problem in the order the form asks for it. Blank returns null: the
 * required-field gate owns empty, and a message about ranges would be the wrong sentence.
 * Unparseable text is reported by the same message as out-of-range, because both are answered by
 * the same action — put the number the box asked for into it.
 */
fun validateCaptureGeometry(
    latitudeText: String,
    longitudeText: String,
    accuracyText: String,
): UiText? {
    if (latitudeText.isNotBlank() && !latitudeInBounds(latitudeText.trim().toDoubleOrNull())) {
        return UiText(R.string.mon_err_latitude_range)
    }
    if (longitudeText.isNotBlank() && !longitudeInBounds(longitudeText.trim().toDoubleOrNull())) {
        return UiText(R.string.mon_err_longitude_range)
    }
    if (accuracyText.isNotBlank() && !accuracyInBounds(accuracyText.trim().toDoubleOrNull())) {
        return UiText(R.string.mon_err_accuracy_range)
    }
    return null
}

/** The same bounds for values already parsed into a record, checked before it is queued. */
fun captureGeometryBoundsError(
    latitude: Double,
    longitude: Double,
    accuracyMeters: Double,
): UiText? = when {
    !latitudeInBounds(latitude) || !longitudeInBounds(longitude) ->
        UiText(R.string.repo_err_coordinates_range)

    !accuracyInBounds(accuracyMeters) -> UiText(R.string.repo_err_accuracy_range)
    else -> null
}
