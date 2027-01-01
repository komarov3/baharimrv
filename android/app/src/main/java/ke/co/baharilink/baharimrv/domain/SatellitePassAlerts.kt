package ke.co.baharilink.baharimrv.domain

import androidx.annotation.StringRes
import java.time.Instant
import ke.co.baharilink.baharimrv.R
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class SatellitePassWindow(
    val passType: String?,
    val windowStart: String?,
    val windowEnd: String?,
    // The backend labels every row it invents. A sandbox `processed` row is a synthetic scene, and an
    // unlabelled window would reach a farmer as a real acquisition, so the label travels with the row.
    val adapterMode: String? = null,
)

/**
 * A pass worth a notification, named by string resource rather than sentence. The selection rules are
 * pure Kotlin and run in a background worker, so there is no composition and no Resources to render
 * against here; the worker resolves these ids through the locale the user picked.
 */
data class SatelliteAlert(
    val dedupeKey: String,
    @StringRes val titleId: Int,
    @StringRes val messageId: Int,
    val args: List<Any>,
)

private val ALERT_TIME_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC)

/**
 * Selects pass notifications without treating orbit predictions as confirmed acquisitions
 * or unavailable-provider placeholders as real passes. Rows the backend labels `sandbox`
 * are synthetic twice over — an invented scene inside an invented window — so they never
 * notify at all; a notification cannot carry a caveat that the data was demo data.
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
        if (pass.adapterMode?.trim()?.lowercase() == "sandbox") continue
        when (pass.passType?.trim()?.lowercase()) {
            "predicted" -> {
                val start = pass.windowStart?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: continue
                if (!start.isAfter(now) || !start.isBefore(upcomingCutoff)) continue
                val key = "$projectId|$start|upcoming"
                alerts[key] = SatelliteAlert(
                    dedupeKey = key,
                    titleId = R.string.notify_satellite_upcoming_title,
                    messageId = R.string.notify_satellite_upcoming_body,
                    args = listOf(projectName, ALERT_TIME_FORMAT.format(start)),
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
                    titleId = R.string.notify_satellite_processed_title,
                    messageId = R.string.notify_satellite_processed_body,
                    args = listOf(projectName, ALERT_TIME_FORMAT.format(end)),
                )
            }
        }
    }
    return alerts.values.toList()
}
