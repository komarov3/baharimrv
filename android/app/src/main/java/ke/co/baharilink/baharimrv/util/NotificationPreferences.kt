package ke.co.baharilink.baharimrv.util

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

object NotificationPreferences {
    const val PREFS_NAME = "notification_preferences"
    const val KEY_SATELLITE_OPT_IN = "satellite_opt_in"

    fun satelliteOptIn(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SATELLITE_OPT_IN, false)

    fun setSatelliteOptIn(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SATELLITE_OPT_IN, enabled)
            .apply()
    }

    fun canPostNotifications(context: Context): Boolean {
        if (!satelliteOptIn(context)) return false
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!manager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }
}
