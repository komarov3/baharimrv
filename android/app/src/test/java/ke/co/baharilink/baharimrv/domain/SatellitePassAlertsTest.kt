package ke.co.baharilink.baharimrv.domain

import ke.co.baharilink.baharimrv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SatellitePassAlertsTest {
    private val now = Instant.parse("2026-12-29T12:00:00Z")

    @Test
    fun upcomingAlertUsesPredictedPassNotProcessedOrUnavailable() {
        val alerts = selectSatelliteAlerts(
            projectId = "p1",
            projectName = "Mida",
            passes = listOf(
                SatellitePassWindow("unavailable", "2026-12-29T14:00:00Z", "2026-12-29T14:15:00Z"),
                SatellitePassWindow("predicted", "2026-12-29T15:00:00Z", "2026-12-29T15:15:00Z"),
                SatellitePassWindow("predicted", "2026-12-31T15:00:00Z", "2026-12-31T15:15:00Z"),
            ),
            now = now,
        )
        assertEquals(1, alerts.size)
        assertTrue(alerts[0].dedupeKey.endsWith("|upcoming"))
        assertEquals(R.string.notify_satellite_upcoming_title, alerts[0].titleId)
        assertEquals(R.string.notify_satellite_upcoming_body, alerts[0].messageId)
        assertEquals(listOf<Any>("Mida", "2026-12-29 15:00 UTC"), alerts[0].args)
    }

    @Test
    fun recentAlertUsesWindowEndWithinLast24Hours() {
        val alerts = selectSatelliteAlerts(
            projectId = "p1",
            projectName = "Mida",
            passes = listOf(
                SatellitePassWindow("processed", "2026-12-28T08:00:00Z", "2026-12-28T08:15:00Z"),
                SatellitePassWindow("processed", "2026-12-29T10:00:00Z", "2026-12-29T10:15:00Z"),
            ),
            now = now,
        )
        assertEquals(1, alerts.size)
        assertEquals("p1|2026-12-29T10:15:00Z|recent", alerts[0].dedupeKey)
        // The processed-pass copy states a window that ended; it must not claim NDVI is available now.
        assertEquals(R.string.notify_satellite_processed_title, alerts[0].titleId)
        assertEquals(listOf<Any>("Mida", "2026-12-29 10:15 UTC"), alerts[0].args)
    }

    @Test
    fun sandboxRowsNeverNotify() {
        // The same instants that alert above, carrying the label the sandbox backend puts on them.
        val alerts = selectSatelliteAlerts(
            projectId = "p1",
            projectName = "Mida",
            passes = listOf(
                SatellitePassWindow("predicted", "2026-12-29T15:00:00Z", "2026-12-29T15:15:00Z", "sandbox"),
                SatellitePassWindow("processed", "2026-12-29T10:00:00Z", "2026-12-29T10:15:00Z", "Sandbox"),
            ),
            now = now,
        )
        assertTrue(alerts.isEmpty())
    }

    @Test
    fun labelledLiveRowsStillNotifyAndSoDoesAnUnlabelledRow() {
        // The filter must not swallow real notifications. Null adapterMode is the pre-existing contract.
        val live = selectSatelliteAlerts(
            projectId = "p1",
            projectName = "Mida",
            passes = listOf(
                SatellitePassWindow("predicted", "2026-12-29T15:00:00Z", "2026-12-29T15:15:00Z", "live"),
                SatellitePassWindow("processed", "2026-12-29T10:00:00Z", "2026-12-29T10:15:00Z", "live"),
            ),
            now = now,
        )
        assertEquals(2, live.size)
        val unlabelled = selectSatelliteAlerts(
            projectId = "p1",
            projectName = "Mida",
            passes = listOf(SatellitePassWindow("predicted", "2026-12-29T15:00:00Z", "2026-12-29T15:15:00Z")),
            now = now,
        )
        assertEquals(1, unlabelled.size)
    }
}
