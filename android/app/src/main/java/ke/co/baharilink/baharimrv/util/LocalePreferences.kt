package ke.co.baharilink.baharimrv.util

import android.content.Context
import android.os.Build
import android.os.LocaleList
import java.util.Locale

object LocalePreferences {
    const val PREFS_NAME = "locale_preferences"
    const val KEY_LANGUAGE_TAG = "language_tag"

    const val TAG_SYSTEM = ""
    const val TAG_ENGLISH = "en"
    const val TAG_SWAHILI = "sw"

    fun languageTag(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE_TAG, TAG_SYSTEM)
            .orEmpty()
            .trim()

    fun setLanguageTag(context: Context, tag: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE_TAG, tag)
            .apply()
    }

    fun wrapContext(base: Context): Context {
        val tag = languageTag(base)
        if (tag.isBlank()) return base
        val locale = Locale(tag)
        val config = android.content.res.Configuration(base.resources.configuration)
        config.setLocale(locale)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            config.setLocales(LocaleList(locale))
        }
        return base.createConfigurationContext(config)
    }
}
