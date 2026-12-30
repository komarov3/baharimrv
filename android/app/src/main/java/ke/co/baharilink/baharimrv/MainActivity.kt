package ke.co.baharilink.baharimrv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.AndroidEntryPoint
import ke.co.baharilink.baharimrv.sync.SatelliteNotificationWorker
import ke.co.baharilink.baharimrv.ui.AppRoot
import ke.co.baharilink.baharimrv.ui.theme.BahariMrvTheme
import ke.co.baharilink.baharimrv.util.IntentRouteSafety
import ke.co.baharilink.baharimrv.util.LocalePreferences
import java.util.concurrent.TimeUnit

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private var authCallback by mutableStateOf<Uri?>(null)
    private var externalRoute by mutableStateOf<String?>(null)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocalePreferences.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        authCallback = IntentRouteSafety.authCallbackUri(intent, BuildConfig.JAHAZI_REDIRECT_URI)
        externalRoute = IntentRouteSafety.satelliteRouteFromIntent(intent?.action, intent?.getStringExtra(EXTRA_ROUTE))
        val workRequest = PeriodicWorkRequestBuilder<SatelliteNotificationWorker>(12, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            SatelliteNotificationWorker.UNIQUE_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            workRequest,
        )
        setContent {
            BahariMrvTheme {
                AppRoot(
                    authCallback = authCallback,
                    onAuthCallbackHandled = { authCallback = null },
                    externalRoute = externalRoute,
                    onExternalRouteHandled = { externalRoute = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == Intent.ACTION_VIEW) {
            authCallback = IntentRouteSafety.authCallbackUri(intent, BuildConfig.JAHAZI_REDIRECT_URI)
        }
        IntentRouteSafety.satelliteRouteFromIntent(intent.action, intent.getStringExtra(EXTRA_ROUTE))
            ?.let { externalRoute = it }
    }

    companion object {
        const val ACTION_OPEN_ROUTE = IntentRouteSafety.ACTION_OPEN_ROUTE
        const val EXTRA_ROUTE = "route"
    }
}
