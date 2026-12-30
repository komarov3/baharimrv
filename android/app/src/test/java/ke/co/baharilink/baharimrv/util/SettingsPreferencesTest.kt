package ke.co.baharilink.baharimrv.util

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
