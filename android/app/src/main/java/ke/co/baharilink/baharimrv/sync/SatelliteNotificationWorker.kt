package ke.co.baharilink.baharimrv.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import ke.co.baharilink.baharimrv.MainActivity
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.repository.ProjectRepository
import ke.co.baharilink.baharimrv.domain.SatellitePassWindow
import ke.co.baharilink.baharimrv.domain.selectSatelliteAlerts
import ke.co.baharilink.baharimrv.util.LocalePreferences
import ke.co.baharilink.baharimrv.util.NotificationPreferences
import retrofit2.HttpException
import java.io.IOException
import java.time.Instant

@HiltWorker
class SatelliteNotificationWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val repository: ProjectRepository,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        if (!NotificationPreferences.canPostNotifications(applicationContext)) {
            return Result.success()
        }
        return try {
            val projects = repository.projects().rows
            val prefs = applicationContext.getSharedPreferences(PREFS_DEDUPE, Context.MODE_PRIVATE)
            val notified = prefs.getStringSet(KEY_NOTIFIED_KEYS, emptySet()).orEmpty().toMutableSet()
            val now = Instant.now()
            projects.forEach { project ->
                val passes = try {
                    repository.satellitePasses(project.id, "S2")
                } catch (e: HttpException) {
                    if (e.code() in listOf(401, 403, 404)) return@forEach else throw e
                } catch (e: IOException) {
                    throw e
                } catch (e: Exception) {
                    return@forEach
                }
                val windows = passes.map {
                    SatellitePassWindow(it.passType, it.windowStart, it.windowEnd, it.adapterMode)
                }
                for (alert in selectSatelliteAlerts(project.id, project.name, windows, now)) {
                    if (notified.add(alert.dedupeKey)) {
                        notify(
                            project.id,
                            alert.dedupeKey,
                            copy.getString(alert.titleId),
                            copy.getString(alert.messageId, *alert.args.toTypedArray()),
                        )
                    }
                }
            }
            prefs.edit().putStringSet(KEY_NOTIFIED_KEYS, notified.toList().takeLast(200).toSet()).apply()
            Result.success()
        } catch (e: HttpException) {
            if (e.code() in 400..499) Result.failure() else retryOrFail()
        } catch (e: Exception) {
            retryOrFail()
        }
    }

    /** Notification copy in the language the user picked inside the app, not the device default. */
    private val copy: android.content.res.Resources
        get() = LocalePreferences.wrapContext(applicationContext).resources

    private fun retryOrFail(): Result =
        if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()

    private fun notify(projectId: String, dedupeKey: String, title: String, message: String) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                copy.getString(R.string.notify_channel_satellite),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            manager.createNotificationChannel(channel)
        }
        val launchIntent = Intent(applicationContext, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_ROUTE
            putExtra(MainActivity.EXTRA_ROUTE, "satellite/${Uri.encode(projectId)}")
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            dedupeKey.hashCode(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_sat)
            .setContentTitle(title)
            .setContentText(message)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        manager.notify(NOTIFICATION_TAG, dedupeKey.hashCode(), notification)
    }

    companion object {
        const val CHANNEL_ID = "satellite_passes"
        const val UNIQUE_WORK = "satellite_pass_notifications"
        private const val NOTIFICATION_TAG = "satellite"
        private const val PREFS_DEDUPE = "satellite_notification_dedupe"
        private const val KEY_NOTIFIED_KEYS = "notified_keys"
        private const val MAX_ATTEMPTS = 3
    }
}
