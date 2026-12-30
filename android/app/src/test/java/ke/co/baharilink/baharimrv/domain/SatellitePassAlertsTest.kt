package ke.co.baharilink.baharimrv.domain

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
        assertTrue(alerts[0].message.contains("not a confirmed acquisition"))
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
        assertFalse(alerts[0].message.contains("available now"))
    }
}
