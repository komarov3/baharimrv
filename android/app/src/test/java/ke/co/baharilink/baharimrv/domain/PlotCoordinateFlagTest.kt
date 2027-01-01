package ke.co.baharilink.baharimrv.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PlotCoordinateFlagTest {
    private val boundaryType = "Polygon"
    private val boundaryCoords = listOf(
        listOf(
            listOf(39.0, -4.001),
            listOf(39.002, -4.001),
            listOf(39.002, -3.999),
            listOf(39.0, -3.999),
            listOf(39.0, -4.001),
        ),
    )

    private val surveyed = buildPlotGeometryReference(boundaryType, boundaryCoords, -4.0, 39.0, "2.2")
    private val estimated = buildPlotGeometryReference(null, null, -4.0, 39.0, "4")
    private val empty = buildPlotGeometryReference(null, null, null, null, null)

    @Test
    fun surveyedBoundaryIsPreferredAndInvalidPolygonFallsBack() {
        assertEquals(BASIS_SURVEYED_BOUNDARY, surveyed.basis)
        assertEquals(5, surveyed.ring.size)
        val badRing = listOf(listOf(listOf(39.0, -4.0), listOf(39.1, -4.0), listOf(39.1, -4.1)))
        val fallback = buildPlotGeometryReference("Polygon", badRing, -4.0, 39.0, "4")
        assertEquals(BASIS_ESTIMATED_CELL, fallback.basis)
        val side = (fallback.ring[3].second - fallback.ring[0].second) * 111320.0
        assertTrue(abs(side - 200.0) < 0.5)
        assertEquals(BASIS_NONE, buildPlotGeometryReference(null, null, 95.0, 39.0, "4").basis)
        assertEquals(BASIS_NONE, buildPlotGeometryReference(null, null, -4.0, 39.0, "not-a-number").basis)
    }

    @Test
    fun distanceOutsideRingMatchesPointInRing() {
        assertEquals(0.0, distanceOutsideRingMetres(surveyed.ring, -4.0, 39.001), 0.0)
        val d = distanceOutsideRingMetres(surveyed.ring, -3.999 + 100.0 / 111320.0, 39.001)
        assertTrue("expected ~100 m outside, got $d", abs(d - 100.0) < 2.0)
    }

    @Test
    fun parityTableMatchesBackendLabelsAndLevels() {
        data class Row(
            val ref: PlotGeometryReference,
            val lat: Double?,
            val lon: Double?,
            val acc: Double?,
            val source: String,
            val wantLevel: String,
            val wantCont: String,
            val wantBasis: String,
            val wantDistNil: Boolean = false,
            val wantLabel: String,
        )

        val rows = listOf(
            Row(
                surveyed, -4.0, 39.001, 12.0, "gps",
                "ok", "inside", "surveyed_boundary",
                wantLabel = "Inside surveyed plot boundary · GPS ±12 m",
            ),
            Row(
                surveyed, -3.999 + 100.0 / 111320.0, 39.001, 18.0, "gps",
                "warning", "outside", "surveyed_boundary",
                wantLabel = "~100 m outside surveyed plot boundary · GPS ±18 m",
            ),
            Row(
                surveyed, -4.0, 39.001, 50.0, "gps",
                "caution", "inside", "surveyed_boundary",
                wantLabel = "Inside surveyed plot boundary · GPS ±50 m",
            ),
            Row(
                surveyed, -4.0, 39.001, 150.0, "gps",
                "warning", "inside", "surveyed_boundary",
                wantLabel = "Inside surveyed plot boundary · GPS ±150 m",
            ),
            Row(
                surveyed, -4.0, 39.001, 10.0, "manual",
                "caution", "inside", "surveyed_boundary",
                wantLabel = "Inside surveyed plot boundary · Manual coordinates (unverified, reported ±10 m)",
            ),
            Row(
                surveyed, -4.0, 39.001, 15.0, "network",
                "caution", "inside", "surveyed_boundary",
                wantLabel = "Inside surveyed plot boundary · Network location ±15 m (not satellite GPS)",
            ),
            Row(
                estimated, -4.0, 39.0, 12.0, "gps",
                "caution", "inside", "estimated_cell",
                wantLabel = "Inside estimated plot cell (no surveyed boundary) · GPS ±12 m",
            ),
            Row(
                estimated, -4.0 + 0.0018, 39.0, 12.0, "gps",
                "caution", "outside", "estimated_cell",
                wantLabel = "~100 m outside estimated plot cell (no surveyed boundary) · GPS ±12 m",
            ),
            Row(
                empty, -4.0, 39.0, 12.0, "gps",
                "caution", "unknown", "none", wantDistNil = true,
                wantLabel = "Plot containment unknown (no boundary or pin) · GPS ±12 m",
            ),
            Row(
                surveyed, 91.0, 39.0, 10.0, "gps",
                "warning", "unknown", "surveyed_boundary", wantDistNil = true,
                wantLabel = "Coordinates unrecorded or invalid — cannot check plot containment",
            ),
            Row(
                surveyed, -4.0, 39.001, 12.0, "unrecorded",
                "caution", "inside", "surveyed_boundary",
                wantLabel = "Inside surveyed plot boundary · Location source unrecorded",
            ),
            Row(
                surveyed, -4.0, 39.001, 0.0, "gps",
                "caution", "inside", "surveyed_boundary",
                wantLabel = "Inside surveyed plot boundary · GPS accuracy unrecorded",
            ),
        )

        for (row in rows) {
            val got = evaluatePlotCoordinateFlag(row.ref, row.lat, row.lon, row.acc, row.source)
            assertEquals(row.wantLevel, got.level)
            assertEquals(row.wantCont, got.containment)
            assertEquals(row.wantBasis, got.containmentBasis)
            if (row.wantDistNil) assertNull(got.distanceOutsideMeters)
            assertEquals(row.wantLabel, got.label)
        }
    }

    @Test
    fun mockFindingEscalatesEveryLevelWithoutRewritingTheReason() {
        // Geometry alone calls this a clean fix inside a surveyed boundary. Only the device's own
        // account of how the fix was obtained says otherwise.
        val clean = evaluatePlotCoordinateFlag(surveyed, -4.0, 39.001, 12.0, "gps")
        assertEquals(COORDINATE_FLAG_OK, clean.level)
        val mocked = withMockLocationFinding(clean)
        assertEquals(COORDINATE_FLAG_WARNING, mocked.level)
        assertEquals("$MOCK_LOCATION_LABEL · Inside surveyed plot boundary · GPS ±12 m", mocked.label)
        // Pinned as a literal, not through the const, because the string is the API contract:
        // backend/internal/geo/plot_flag.go MockLocationLabel has to read exactly this.
        assertEquals("Device reported a mock location", MOCK_LOCATION_LABEL)

        // The finding adds to an existing reason instead of replacing it, and applying it twice
        // cannot stack the prefix.
        val outside = evaluatePlotCoordinateFlag(surveyed, -3.999 + 100.0 / 111320.0, 39.001, 18.0, "gps")
        assertEquals(
            "$MOCK_LOCATION_LABEL · " + outside.label,
            withMockLocationFinding(withMockLocationFinding(outside)).label,
        )

        // Containment and distance are geometry; the claim does not touch them, and neither does
        // the chip text the list row shows.
        assertEquals(CONTAINMENT_INSIDE, mocked.containment)
        assertEquals(BASIS_SURVEYED_BOUNDARY, mocked.containmentBasis)
        assertEquals(0.0, mocked.distanceOutsideMeters)
        assertEquals("Inside plot boundary", plotCoordinateFlagChipLabel(mocked))
        assertEquals(COORDINATE_FLAG_CAUTION, evaluatePlotCoordinateFlag(surveyed, -4.0, 39.001, 50.0, "gps").level)
        assertEquals(COORDINATE_FLAG_WARNING, withMockLocationFinding(
            evaluatePlotCoordinateFlag(surveyed, -4.0, 39.001, 50.0, "gps"),
        ).level)
    }

    @Test
    fun outsideDistanceIsRoundedWholeMetresAndNeverHalfUpOnAccuracy() {
        val got = evaluatePlotCoordinateFlag(surveyed, -3.999 + 120.0 / 111320.0, 39.001, 18.0, "gps")
        assertEquals(120.0, got.distanceOutsideMeters)
        assertEquals("~120 m outside surveyed plot boundary · GPS ±18 m", got.label)
        // Go fmt %.0f uses half-to-even: 12.5 -> 12.
        val halfEven = evaluatePlotCoordinateFlag(surveyed, -4.0, 39.001, 12.5, "gps")
        assertEquals("Inside surveyed plot boundary · GPS ±12 m", halfEven.label)
        assertEquals("Outside plot boundary", plotCoordinateFlagChipLabel(got))
    }

    @Test
    fun theSubmitGateCoversOnlyWhatTheDeviceItselfReports() {
        assertEquals(
            listOf(CoordinateAckReason.MOCKED_LOCATION),
            captureCoordinateAckReasons(accuracyMeters = 12.0, locationMocked = true),
        )
        assertEquals(
            listOf(CoordinateAckReason.LOW_ACCURACY),
            captureCoordinateAckReasons(accuracyMeters = 100.1, locationMocked = false),
        )
        assertEquals(
            listOf(CoordinateAckReason.MOCKED_LOCATION, CoordinateAckReason.LOW_ACCURACY),
            captureCoordinateAckReasons(accuracyMeters = 400.0, locationMocked = true),
        )
        // The threshold is exclusive, so the gate and the warning agree: exactly 100 m is caution.
        assertEquals(emptyList<CoordinateAckReason>(), captureCoordinateAckReasons(100.0, false))
        // Unknown accuracy is a caution a reviewer reads, not a confirmation a monitor signs.
        assertEquals(emptyList<CoordinateAckReason>(), captureCoordinateAckReasons(null, false))
        assertEquals(
            listOf(CoordinateAckReason.MOCKED_LOCATION),
            captureCoordinateAckReasons(null, true),
        )
    }
}
