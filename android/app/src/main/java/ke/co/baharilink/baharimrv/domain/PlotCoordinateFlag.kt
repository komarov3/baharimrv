package ke.co.baharilink.baharimrv.domain

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt

// Mirrors backend/internal/geo/plot_flag.go. Keep constants, math and label wording
// identical on both layers so capture-time warnings match server review flags.
const val COORDINATE_FLAG_OK = "ok"
const val COORDINATE_FLAG_CAUTION = "caution"
const val COORDINATE_FLAG_WARNING = "warning"

/**
 * Prefix for a flag whose capture the device reported as a mocked fix. Byte-identical to
 * MockLocationLabel in backend/internal/geo/plot_flag.go, and shown untranslated like the rest of
 * the flag labels: a reviewer and a monitor have to read the same finding.
 */
const val MOCK_LOCATION_LABEL = "Device reported a mock location"

const val CONTAINMENT_INSIDE = "inside"
const val CONTAINMENT_OUTSIDE = "outside"
const val CONTAINMENT_UNKNOWN = "unknown"

const val BASIS_SURVEYED_BOUNDARY = "surveyed_boundary"
const val BASIS_ESTIMATED_CELL = "estimated_cell"
const val BASIS_NONE = "none"

private const val MIN_CELL_SIDE_METRES = 30.0
/** The submit gate below quotes this number to the monitor, so it is public. */
const val LOW_ACCURACY_WARNING_METRES = 100.0
private const val GOOD_GPS_ACCURACY_METRES = 30.0

/** Ring vertices are (lon, lat) pairs, closed (first == last). */
data class PlotGeometryReference(
    val ring: PlotRing,
    val basis: String,
)

data class PlotCoordinateFlag(
    val level: String,
    val containment: String,
    val containmentBasis: String,
    val distanceOutsideMeters: Double?,
    val label: String,
)

fun buildPlotGeometryReference(
    boundaryType: String?,
    boundaryCoordinates: List<List<List<Double>>>?,
    centroidLatitude: Double?,
    centroidLongitude: Double?,
    areaHectares: String?,
): PlotGeometryReference {
    parseOuterRing(boundaryType, boundaryCoordinates)?.let { ring ->
        return PlotGeometryReference(ring, BASIS_SURVEYED_BOUNDARY)
    }
    val area = areaHectares?.trim()?.toDoubleOrNull()
    if (area != null && area.isFinite() && area > 0 &&
        centroidLatitude != null && centroidLongitude != null &&
        centroidLatitude.isFinite() && centroidLongitude.isFinite() &&
        centroidLatitude in -90.0..90.0 && centroidLongitude in -180.0..180.0
    ) {
        return PlotGeometryReference(cellRing(centroidLatitude, centroidLongitude, area), BASIS_ESTIMATED_CELL)
    }
    return PlotGeometryReference(emptyList(), BASIS_NONE)
}

fun parseOuterRing(
    boundaryType: String?,
    boundaryCoordinates: List<List<List<Double>>>?,
): PlotRing? {
    if (boundaryType != "Polygon" || boundaryCoordinates == null || boundaryCoordinates.size != 1) return null
    val raw = boundaryCoordinates[0]
    if (raw.size < 4) return null
    val ring = ArrayList<Pair<Double, Double>>(raw.size)
    for (v in raw) {
        if (v.size < 2) return null
        val lon = v[0]
        val lat = v[1]
        if (!lon.isFinite() || !lat.isFinite() || lon < -180.0 || lon > 180.0 || lat < -90.0 || lat > 90.0) return null
        ring.add(lon to lat)
    }
    if (ring.first() != ring.last()) return null
    return ring
}

fun cellRing(lat: Double, lon: Double, areaHectares: Double): PlotRing {
    val side = max(sqrt(max(areaHectares, 0.0) * 10_000), MIN_CELL_SIDE_METRES)
    val dlat = side / 2 / METRES_PER_DEGREE_LAT
    var cosLat = cos(lat * PI / 180)
    if (cosLat == 0.0) cosLat = 1.0
    val dlon = side / 2 / (METRES_PER_DEGREE_LAT * cosLat)
    val west = lon - dlon
    val east = lon + dlon
    val south = lat - dlat
    val north = lat + dlat
    return listOf(west to south, east to south, east to north, west to north, west to south)
}

private fun projectAround(ring: PlotRing, lat0: Double, lon0: Double): Pair<List<Double>, List<Double>> {
    var cosLat = cos(lat0 * PI / 180)
    if (cosLat == 0.0) cosLat = 1.0
    val x = ArrayList<Double>(ring.size)
    val y = ArrayList<Double>(ring.size)
    for (v in ring) {
        x.add((v.first - lon0) * cosLat * METRES_PER_DEGREE_LAT)
        y.add((v.second - lat0) * METRES_PER_DEGREE_LAT)
    }
    return x to y
}

fun distanceOutsideRingMetres(ring: PlotRing, lat: Double, lon: Double): Double {
    if (pointInRing(ring, lat, lon)) return 0.0
    val (x, y) = projectAround(ring, lat, lon)
    var minDist = Double.POSITIVE_INFINITY
    for (i in 1 until x.size) {
        val dx = x[i] - x[i - 1]
        val dy = y[i] - y[i - 1]
        val lenSq = dx * dx + dy * dy
        var t = 0.0
        if (lenSq > 0.0) {
            t = -(x[i - 1] * dx + y[i - 1] * dy) / lenSq
            t = min(1.0, max(0.0, t))
        }
        val px = x[i - 1] + t * dx
        val py = y[i - 1] + t * dy
        val d = hypot(px, py)
        if (d < minDist) minDist = d
    }
    return if (minDist.isInfinite()) 0.0 else minDist
}

/**
 * Non-blocking, read-only check of coordinates against the cached plot reference.
 * "ok" (green) is reserved for genuine satellite GPS inside a surveyed boundary with
 * good accuracy; manual, network, unrecorded or estimated-cell results never get "ok".
 */
fun evaluatePlotCoordinateFlag(
    ref: PlotGeometryReference,
    latitude: Double?,
    longitude: Double?,
    accuracyMeters: Double?,
    coordinateSource: String?,
): PlotCoordinateFlag {
    val basis = when (ref.basis) {
        BASIS_SURVEYED_BOUNDARY, BASIS_ESTIMATED_CELL -> if (ref.ring.size >= 4) ref.basis else BASIS_NONE
        else -> BASIS_NONE
    }

    val source = normalizeCoordinateSource(coordinateSource)
    val accuracyKnown = accuracyMeters != null && accuracyMeters.isFinite() && accuracyMeters > 0
    val locationPart = locationSourcePart(source, accuracyMeters ?: 0.0, accuracyKnown)

    val coordsValid = latitude != null && longitude != null &&
        latitude.isFinite() && longitude.isFinite() &&
        latitude in -90.0..90.0 && longitude in -180.0..180.0
    if (!coordsValid) {
        return PlotCoordinateFlag(
            level = COORDINATE_FLAG_WARNING,
            containment = CONTAINMENT_UNKNOWN,
            containmentBasis = basis,
            distanceOutsideMeters = null,
            label = "Coordinates unrecorded or invalid — cannot check plot containment",
        )
    }

    var containment = CONTAINMENT_UNKNOWN
    var distanceOutsideMeters: Double? = null
    var distanceOutside = 0.0
    if (basis != BASIS_NONE) {
        if (pointInRing(ref.ring, latitude, longitude)) {
            containment = CONTAINMENT_INSIDE
            distanceOutsideMeters = 0.0
        } else {
            containment = CONTAINMENT_OUTSIDE
            distanceOutside = distanceOutsideRingMetres(ref.ring, latitude, longitude)
            distanceOutsideMeters = floor(distanceOutside + 0.5)
        }
    }

    val level = when {
        (containment == CONTAINMENT_OUTSIDE && basis == BASIS_SURVEYED_BOUNDARY) ||
            (accuracyKnown && accuracyMeters!! > LOW_ACCURACY_WARNING_METRES) -> COORDINATE_FLAG_WARNING

        containment != CONTAINMENT_INSIDE || basis != BASIS_SURVEYED_BOUNDARY ||
            source != COORDINATE_SOURCE_GPS || !accuracyKnown || accuracyMeters!! > GOOD_GPS_ACCURACY_METRES ->
            COORDINATE_FLAG_CAUTION

        else -> COORDINATE_FLAG_OK
    }

    val containmentPart = when (basis) {
        BASIS_SURVEYED_BOUNDARY -> if (containment == CONTAINMENT_INSIDE) {
            "Inside surveyed plot boundary"
        } else {
            formatOutsideDistance(distanceOutside) + " outside surveyed plot boundary"
        }

        BASIS_ESTIMATED_CELL -> if (containment == CONTAINMENT_INSIDE) {
            "Inside estimated plot cell (no surveyed boundary)"
        } else {
            formatOutsideDistance(distanceOutside) + " outside estimated plot cell (no surveyed boundary)"
        }

        else -> "Plot containment unknown (no boundary or pin)"
    }

    return PlotCoordinateFlag(
        level = level,
        containment = containment,
        containmentBasis = basis,
        distanceOutsideMeters = distanceOutsideMeters,
        label = "$containmentPart · $locationPart",
    )
}

/**
 * Applies the device's own mock-fix claim to a flag computed from geometry alone. It can only make
 * a record look worse: "ok" and "caution" become "warning", and a warning keeps its own reason
 * with the mock notice in front of it. Mirrors ApplyMockLocation in
 * backend/internal/geo/plot_flag.go — change one side and the parity table changes with it.
 */
fun withMockLocationFinding(flag: PlotCoordinateFlag): PlotCoordinateFlag {
    val label = if (flag.label.startsWith(MOCK_LOCATION_LABEL)) {
        flag.label
    } else {
        "Device reported a mock location · " + flag.label
    }
    val level = if (flag.level == COORDINATE_FLAG_WARNING) flag.level else COORDINATE_FLAG_WARNING
    return flag.copy(level = level, label = label)
}

/**
 * Why a capture has to be confirmed before it may be stored, as findings rather than sentences, so
 * the gate and the dialog cannot disagree about what was shown.
 *
 * Device-side only: no Go counterpart, checked 2027-01-01. The server flags `lowAccuracy` at the same
 * 100 m after the fact (backend/internal/mrv/monitoring.go:32) but nothing stops a submission there —
 * the confirmation is a promise to the person holding the phone, not a claim a reviewer can verify.
 * Only the two findings the phone itself reports qualify: a mocked fix, and accuracy past the warning
 * threshold. Unknown accuracy and manual entry stay caution-grade, as they do in the flag above, and
 * plot containment needs the plot ring, which `CaptureInput` does not carry — so containment stays a
 * sheet-side notice and the repository never asks about it.
 */
enum class CoordinateAckReason { MOCKED_LOCATION, LOW_ACCURACY }

fun captureCoordinateAckReasons(
    accuracyMeters: Double?,
    locationMocked: Boolean,
): List<CoordinateAckReason> = buildList {
    if (locationMocked) add(CoordinateAckReason.MOCKED_LOCATION)
    if (accuracyMeters != null && accuracyMeters > LOW_ACCURACY_WARNING_METRES) {
        add(CoordinateAckReason.LOW_ACCURACY)
    }
}

fun plotCoordinateFlagChipLabel(flag: PlotCoordinateFlag): String =
    plotCoordinateFlagChipLabelForParts(flag.containment, flag.containmentBasis)

fun plotCoordinateFlagChipLabelForParts(containment: String?, basis: String?): String = when {
    containment == CONTAINMENT_INSIDE && basis == BASIS_SURVEYED_BOUNDARY -> "Inside plot boundary"
    containment == CONTAINMENT_OUTSIDE && basis == BASIS_SURVEYED_BOUNDARY -> "Outside plot boundary"
    basis == BASIS_ESTIMATED_CELL ->
        if (containment == CONTAINMENT_OUTSIDE) "Outside est. plot cell" else "Estimated plot cell only"
    else -> "Plot containment unknown"
}

private fun locationSourcePart(source: String, accuracyMeters: Double, accuracyKnown: Boolean): String = when (source) {
    COORDINATE_SOURCE_GPS ->
        if (accuracyKnown) "GPS ±${formatWholeHalfEven(accuracyMeters)} m" else "GPS accuracy unrecorded"
    COORDINATE_SOURCE_NETWORK ->
        if (accuracyKnown) {
            "Network location ±${formatWholeHalfEven(accuracyMeters)} m (not satellite GPS)"
        } else {
            "Network location (accuracy unrecorded, not satellite GPS)"
        }
    COORDINATE_SOURCE_MANUAL ->
        if (accuracyKnown) {
            "Manual coordinates (unverified, reported ±${formatWholeHalfEven(accuracyMeters)} m)"
        } else {
            "Manual coordinates (unverified)"
        }
    else -> "Location source unrecorded"
}

private fun formatWholeHalfEven(value: Double): String = round(value).toLong().toString()

private fun formatOutsideDistance(d: Double): String =
    if (d < 1) "<1 m" else "~${floor(d + 0.5).toInt()} m"
