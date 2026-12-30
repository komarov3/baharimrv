package ke.co.baharilink.baharimrv.domain

import java.math.BigDecimal

const val COORDINATE_SOURCE_GPS = "gps"
const val COORDINATE_SOURCE_NETWORK = "network"
const val COORDINATE_SOURCE_MANUAL = "manual"
const val COORDINATE_SOURCE_UNRECORDED = "unrecorded"

val VALID_COORDINATE_SOURCES = setOf(
    COORDINATE_SOURCE_GPS,
    COORDINATE_SOURCE_NETWORK,
    COORDINATE_SOURCE_MANUAL,
    COORDINATE_SOURCE_UNRECORDED,
)

fun normalizeCoordinateSource(value: String?): String {
    val normalized = value?.trim()?.lowercase().orEmpty()
    return if (normalized in VALID_COORDINATE_SOURCES) normalized else COORDINATE_SOURCE_UNRECORDED
}

fun formatCoordinateAccuracy(value: Double): String =
    BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

enum class CoordinateSourceTone { VERIFIED_GPS, NETWORK, MANUAL, UNRECORDED }

data class CoordinateSourceLabel(val text: String, val tone: CoordinateSourceTone)

/**
 * Only a genuine GPS_PROVIDER fix is labelled satellite GPS. Network, manual and
 * legacy pre-v2 rows all carry non-green labels that state their real provenance.
 */
fun coordinateSourceLabel(source: String?, accuracyText: String? = null): CoordinateSourceLabel {
    val accuracy = accuracyText?.takeIf { it.isNotBlank() } ?: "?"
    return when (normalizeCoordinateSource(source)) {
        COORDINATE_SOURCE_GPS -> CoordinateSourceLabel(
            text = "GPS ±$accuracy m",
            tone = CoordinateSourceTone.VERIFIED_GPS,
        )
        COORDINATE_SOURCE_NETWORK -> CoordinateSourceLabel(
            text = "Network location ±$accuracy m · not satellite GPS",
            tone = CoordinateSourceTone.NETWORK,
        )
        COORDINATE_SOURCE_MANUAL -> CoordinateSourceLabel(
            text = "Manual coords · unverified",
            tone = CoordinateSourceTone.MANUAL,
        )
        else -> CoordinateSourceLabel(
            text = "Unrecorded location · unverified",
            tone = CoordinateSourceTone.UNRECORDED,
        )
    }
}
