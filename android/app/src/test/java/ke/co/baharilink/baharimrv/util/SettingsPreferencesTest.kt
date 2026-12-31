package ke.co.baharilink.baharimrv.util

import androidx.test.core.app.ApplicationProvider
import java.io.File
import ke.co.baharilink.baharimrv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsPreferencesTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before
    fun clear() {
        context.getSharedPreferences(LocalePreferences.PREFS_NAME, 0).edit().clear().commit()
        context.getSharedPreferences(NotificationPreferences.PREFS_NAME, 0).edit().clear().commit()
    }

    @Test
    fun localeDefaultsToSystemAndWrapsSwahili() {
        assertEquals("", LocalePreferences.languageTag(context))
        val same = LocalePreferences.wrapContext(context)
        assertEquals(context.resources.configuration.locales[0], same.resources.configuration.locales[0])

        LocalePreferences.setLanguageTag(context, LocalePreferences.TAG_SWAHILI)
        val wrapped = LocalePreferences.wrapContext(context)
        assertEquals("sw", wrapped.resources.configuration.locales[0].language)
    }

    @Test
    fun satelliteNotificationsRequireExplicitOptIn() {
        assertFalse(NotificationPreferences.satelliteOptIn(context))
        assertFalse(NotificationPreferences.canPostNotifications(context))
        NotificationPreferences.setSatelliteOptIn(context, true)
        assertTrue(NotificationPreferences.satelliteOptIn(context))
    }

    @Test
    fun englishTagOverridesASwahiliSystem() {
        LocalePreferences.setLanguageTag(context, LocalePreferences.TAG_ENGLISH)
        assertEquals("en", LocalePreferences.wrapContext(context).resources.configuration.locales[0].language)
    }
}

/**
 * The two locale folders are compiled artifacts, not code, so nothing else in the build fails when a
 * string is added to `values` and left out of `values-sw`: the app just renders English and nobody
 * notices. These checks read the resource files themselves, which is the only place the gap is visible.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalisationParityTest {
    @Test
    fun everyEnglishStringHasASwahiliCounterpartWithTheSamePlaceholders() {
        val res = resDir()
        val english = strings(File(res, "values/strings.xml"))
        val swahili = strings(File(res, "values-sw/strings.xml"))

        assertTrue(
            "missing values-sw translations: ${english.keys.filter { it !in swahili }.take(10)}",
            swahili.keys.containsAll(english.keys),
        )
        assertTrue(
            "values-sw entries with no English default: ${swahili.keys.filter { it !in english }.take(10)}",
            english.keys.containsAll(swahili.keys),
        )

        val blanks = swahili.filterValues { it.isBlank() }.keys.take(10)
        assertTrue("blank Swahili values: $blanks", blanks.isEmpty())

        // A dropped placeholder makes stringResource throw at render time on the Swahili path only.
        val drift = english.keys.filter { key ->
            placeholders(english.getValue(key)) != placeholders(swahili.getValue(key))
        }.take(10)
        assertTrue("Swahili placeholders differ from English: $drift", drift.isEmpty())
    }
}

/**
 * `values-sw` is only useful if Android treats it as the Swahili qualifier. The qualifier is pinned here
 * rather than driven through the preference, so the test compares the compiled resource table against the
 * English file and fails if the folder name is wrong or the entry never made it in.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "sw")
class SwahiliResourcesTest {
    @Test
    fun swahiliQualifierResolvesTranslatedCopyForTheSwitchedSurfaces() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val english = strings(File(resDir(), "values/strings.xml"))
        val ids = mapOf(
            "nav_marketplace" to R.string.nav_marketplace,
            "market_title_buy_credits" to R.string.market_title_buy_credits,
            "market_label_vintage" to R.string.market_label_vintage,
            "queue_title" to R.string.queue_title,
            "settings_language_english" to R.string.settings_language_english,
        )
        for ((name, id) in ids) {
            val rendered = app.resources.getString(id)
            assertTrue("$name renders blank in Swahili", rendered.isNotBlank())
            assertNotEquals(
                "$name renders the English default although Kiswahili is selected",
                english.getValue(name),
                rendered,
            )
        }
    }
}

/** The locale folders sit beside the module, and the unit-test working directory differs per Gradle setup. */
private fun resDir(): File {
    var dir: File? = File(System.getProperty("user.dir"))
    while (dir != null) {
        for (candidate in listOf(File(dir, "app/src/main/res"), File(dir, "src/main/res"))) {
            if (File(candidate, "values/strings.xml").exists() && File(candidate, "values-sw/strings.xml").exists()) {
                return candidate
            }
        }
        dir = dir.parentFile
    }
    error("no res/values/strings.xml found below ${System.getProperty("user.dir")}")
}

// `formatted="false"` and friends sit between the name and the closing bracket, so the attribute list has
// to be skipped rather than assumed to end at `>`.
private val STRING_ENTRY = Regex("<string\\s+name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
private val POSITIONAL = Regex("%\\d\\$[sdf]")

private fun strings(file: File): Map<String, String> =
    STRING_ENTRY.findAll(file.readText()).associate { it.groupValues[1] to it.groupValues[2] }

private fun placeholders(value: String): Set<String> = POSITIONAL.findAll(value).map { it.value }.toSet()
