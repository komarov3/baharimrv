package ke.co.baharilink.baharimrv

import ke.co.baharilink.baharimrv.data.remote.ConditionTideDto
import ke.co.baharilink.baharimrv.data.remote.ConditionWeatherDto
import ke.co.baharilink.baharimrv.data.remote.ConditionsDto
import ke.co.baharilink.baharimrv.ui.monitor.appendEnvironmentToObservations
import ke.co.baharilink.baharimrv.ui.monitor.formatEnvironmentObservationSnippet
import ke.co.baharilink.baharimrv.ui.planting.environmentalMeasurementFields
import ke.co.baharilink.baharimrv.ui.planting.mergeAutofilledCondition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnvironmentalAutofillTest {
    private val conditions = ConditionsDto(
        fetchedAt = "2026-12-31T07:30:00Z",
        weather = ConditionWeatherDto(
            temperatureC = 31.14,
            humidityPct = 71,
            windKph = 14.52,
            precipitationMm = 0.25,
            weatherText = "Mainly clear",
            source = "open-meteo",
        ),
        tide = ConditionTideDto(
            seaLevelHeightM = 0.854,
            state = "Rising tide (flood)",
            waveHeightM = 0.52,
            seaSurfaceTempC = 28.94,
            source = "open-meteo",
        ),
        weatherSummary = "Mainly clear, 31.1°C, 71% humidity, wind 14.5 km/h",
        tideSummary = "Rising tide (flood), sea level +0.85 m MSL",
    )

    @Test
    fun manualWeatherEditIsNotOverwrittenByBackgroundFetch() {
        assertEquals("Calm, overcast per gauge", mergeAutofilledCondition("Calm, overcast per gauge", true, "Sunny, 31°C", false))
        assertEquals("Sunny, 31°C", mergeAutofilledCondition("Calm, overcast per gauge", true, "Sunny, 31°C", true))
    }

    @Test
    fun blankOrUntouchedFieldsAreAutoFilledAndNullSummaryPreservesInput() {
        assertEquals("Sunny, 31°C", mergeAutofilledCondition("", false, "Sunny, 31°C", false))
        assertEquals("Typed", mergeAutofilledCondition("Typed", false, null, false))
        assertEquals("Typed", mergeAutofilledCondition("Typed", false, "  ", false))
        assertEquals("Sunny, 31°C", mergeAutofilledCondition("", true, "Sunny, 31°C", false))
    }

    @Test
    fun measurementFieldsIncludeFormattedValuesAndProvenance() {
        val fields = environmentalMeasurementFields(conditions)
        assertEquals("31.1", fields["temperatureC"])
        assertEquals("71", fields["humidityPct"])
        assertEquals("14.5", fields["windKph"])
        assertEquals("0.25", fields["precipitationMm"])
        assertEquals("0.85", fields["seaLevelHeightM"])
        assertEquals("Rising tide (flood)", fields["tideState"])
        assertEquals("0.52", fields["waveHeightM"])
        assertEquals("28.9", fields["seaSurfaceTempC"])
        assertEquals("open-meteo", fields["conditionsSource"])
        assertEquals("2026-12-31T07:30:00Z", fields["conditionsFetchedAt"])
    }

    @Test
    fun partialConditionsOnlyEmitAvailableMeasurements() {
        val fields = environmentalMeasurementFields(ConditionsDto(tide = conditions.tide, tideSummary = "Tide only"))
        assertFalse(fields.containsKey("temperatureC"))
        assertTrue(fields.containsKey("seaLevelHeightM"))
        assertTrue(environmentalMeasurementFields(null).isEmpty())
    }

    @Test
    fun monitorSnippetFormatsAndAppendsWithoutDuplicatesWithinCap() {
        val snippet = formatEnvironmentObservationSnippet(conditions)
        assertTrue(snippet.startsWith("Tide: Rising tide"))
        assertTrue(snippet.contains("Weather: Mainly clear"))
        val appended = appendEnvironmentToObservations("Crab shells present.", snippet, 4000)
        assertEquals("Crab shells present.\n$snippet", appended)
        assertEquals(appended, appendEnvironmentToObservations(appended, snippet, 4000))
        assertEquals(100, appendEnvironmentToObservations("", snippet, 100).length)
        assertEquals("Existing", appendEnvironmentToObservations("Existing", "  ", 100))
        assertEquals("", formatEnvironmentObservationSnippet(ConditionsDto()))
    }
}
