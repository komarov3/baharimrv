package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bounds shared with `backend/internal/mrv/monitoring.go` `validateCapture`. The boundary rows are
 * the point of this file: the queue used to reject an accuracy of 0.0 the server accepts, and accept
 * readings above 10,000 m it rejects, so the two layers disagreed about the same record.
 */
class CaptureRulesTest {

    // ── the form ────────────────────────────────────────────────────────────────────────────
    @Test
    fun blankIsLeftToTheRequiredGate() {
        assertNull(validateCaptureGeometry("", "", ""))
        assertNull(validateCaptureGeometry("-3.4", "39.9", "12"))
    }

    @Test
    fun latitudeBounds() {
        assertNull(validateCaptureGeometry("90", "", ""))
        assertNull(validateCaptureGeometry("-90", "", ""))
        assertEquals(R.string.mon_err_latitude_range, validateCaptureGeometry("90.1", "", "")!!.id)
        assertEquals(R.string.mon_err_latitude_range, validateCaptureGeometry("-91", "", "")!!.id)
        assertEquals(R.string.mon_err_latitude_range, validateCaptureGeometry("north", "", "")!!.id)
    }

    @Test
    fun longitudeBounds() {
        assertNull(validateCaptureGeometry("", "180", ""))
        assertNull(validateCaptureGeometry("", "-180", ""))
        assertEquals(R.string.mon_err_longitude_range, validateCaptureGeometry("", "180.5", "")!!.id)
        assertEquals(R.string.mon_err_longitude_range, validateCaptureGeometry("", "360", "")!!.id)
    }

    @Test
    fun accuracyAcceptsZeroAndRejectsTheImplausible() {
        assertNull(validateCaptureGeometry("", "", "0"))
        assertNull(validateCaptureGeometry("", "", "10000"))
        assertEquals(R.string.mon_err_accuracy_range, validateCaptureGeometry("", "", "-1")!!.id)
        assertEquals(R.string.mon_err_accuracy_range, validateCaptureGeometry("", "", "10001")!!.id)
    }

    @Test
    fun reportsTheFirstFieldInTheOrderTheFormAsks() {
        // Latitude is above the coordinates row, so it is the box the person is looking at.
        assertEquals(R.string.mon_err_latitude_range, validateCaptureGeometry("999", "999", "-5")!!.id)
        assertEquals(R.string.mon_err_longitude_range, validateCaptureGeometry("-3.4", "999", "-5")!!.id)
    }

    @Test
    fun surroundingWhitespaceIsNotAnError() {
        assertNull(validateCaptureGeometry(" -3.4 ", " 39.9 ", " 12 "))
    }

    // ── the queue ───────────────────────────────────────────────────────────────────────────
    @Test
    fun queueAcceptsWhatTheServerAccepts() {
        assertNull(captureGeometryBoundsError(-3.4, 39.9, 0.0))
        assertNull(captureGeometryBoundsError(90.0, -180.0, 10_000.0))
        assertNotNull(captureGeometryBoundsError(90.0001, 39.9, 12.0))
    }

    @Test
    fun queueRejectsWhatTheServerWouldReject() {
        assertEquals(R.string.repo_err_coordinates_range, captureGeometryBoundsError(91.0, 39.9, 12.0)!!.id)
        assertEquals(R.string.repo_err_coordinates_range, captureGeometryBoundsError(-3.4, -180.1, 12.0)!!.id)
        assertEquals(R.string.repo_err_accuracy_range, captureGeometryBoundsError(-3.4, 39.9, 50_000.0)!!.id)
        assertEquals(R.string.repo_err_accuracy_range, captureGeometryBoundsError(-3.4, 39.9, -0.5)!!.id)
    }

    @Test
    fun nonFiniteValuesFailClosed() {
        assertEquals(R.string.repo_err_coordinates_range, captureGeometryBoundsError(Double.NaN, 39.9, 12.0)!!.id)
        assertEquals(R.string.repo_err_coordinates_range, captureGeometryBoundsError(-3.4, Double.POSITIVE_INFINITY, 12.0)!!.id)
        assertEquals(R.string.repo_err_accuracy_range, captureGeometryBoundsError(-3.4, 39.9, Double.NaN)!!.id)
    }

    @Test
    fun predicatesMatchThePublishedConstants() {
        assertEquals(0.0, MIN_ACCURACY_METRES, 0.0)
        assertEquals(10_000.0, MAX_ACCURACY_METRES, 0.0)
        assertTrue(accuracyInBounds(0.0))
        assertFalse(accuracyInBounds(-0.0001))
        assertFalse(latitudeInBounds(null))
        assertFalse(longitudeInBounds(Double.NaN))
    }
}
