package ke.co.baharilink.baharimrv.domain

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class SatellitePassWindow(
    val passType: String?,
    val windowStart: String?,
    val windowEnd: String?,
)

data class SatelliteAlert(
    val dedupeKey: String,
    val title: String,
    val message: String,
)

private val ALERT_TIME_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC)

/**
 * Selects pass notifications without treating orbit predictions as confirmed acquisitions
 * or unavailable-provider placeholders as real passes.
 */
fun selectSatelliteAlerts(
    projectId: String,
    projectName: String,
    passes: List<SatellitePassWindow>,
    now: Instant = Instant.now(),
): List<SatelliteAlert> {
    val upcomingCutoff = now.plusSeconds(24 * 60 * 60)
    val recentCutoff = now.minusSeconds(24 * 60 * 60)
    val alerts = LinkedHashMap<String, SatelliteAlert>()
    for (pass in passes) {
        when (pass.passType?.trim()?.lowercase()) {
            "predicted" -> {
                val start = pass.windowStart?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: continue
                if (!start.isAfter(now) || !start.isBefore(upcomingCutoff)) continue
                val key = "$projectId|$start|upcoming"
                alerts[key] = SatelliteAlert(
                    dedupeKey = key,
                    title = "Predicted Sentinel-2 window within 24 hours",
                    message = "$projectName: estimated orbit window around ${ALERT_TIME_FORMAT.format(start)} " +
                        "(predicted schedule, not a confirmed acquisition)",
                )
            }
            "processed" -> {
                val end = pass.windowEnd?.let { runCatching { Instant.parse(it) }.getOrNull() }
                    ?: pass.windowStart?.let { runCatching { Instant.parse(it) }.getOrNull() }
                    ?: continue
                if (!end.isBefore(now) || !end.isAfter(recentCutoff)) continue
                val key = "$projectId|$end|recent"
                alerts[key] = SatelliteAlert(
                    dedupeKey = key,
                    title = "Sentinel-2 pass processed recently",
                    message = "$projectName: a pass window ended ${ALERT_TIME_FORMAT.format(end)}; " +
                        "check satellite monitoring for current NDVI availability",
                )
            }
        }
    }
    return alerts.values.toList()
}
