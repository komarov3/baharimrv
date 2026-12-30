package ke.co.baharilink.baharimrv.ui.profile

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.sync.SatelliteNotificationWorker
import ke.co.baharilink.baharimrv.util.LocalePreferences
import ke.co.baharilink.baharimrv.util.NotificationPreferences

@Composable
fun AppSettingsSection() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var languageTag by remember { mutableStateOf(LocalePreferences.languageTag(context)) }
    var optIn by remember { mutableStateOf(NotificationPreferences.satelliteOptIn(context)) }
    var permissionGranted by remember { mutableStateOf(hasNotificationPermission(context)) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        permissionGranted = granted
        NotificationPreferences.setSatelliteOptIn(context, granted)
        optIn = granted
        if (granted) enqueueImmediatePassCheck(context)
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionGranted = hasNotificationPermission(context)
                optIn = NotificationPreferences.satelliteOptIn(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                text = stringResource(R.string.settings_section),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.settings_language),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
            )
            val options = listOf(
                LocalePreferences.TAG_SYSTEM to stringResource(R.string.settings_language_system),
                LocalePreferences.TAG_ENGLISH to stringResource(R.string.settings_language_english),
                LocalePreferences.TAG_SWAHILI to stringResource(R.string.settings_language_swahili),
            )
            options.forEach { (tag, label) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            languageTag = tag
                            LocalePreferences.setLanguageTag(context, tag)
                            context.findActivity()?.recreate()
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = languageTag == tag,
                        onClick = {
                            languageTag = tag
                            LocalePreferences.setLanguageTag(context, tag)
                            context.findActivity()?.recreate()
                        },
                    )
                    SpacerWidth8()
                    Text(text = label, style = MaterialTheme.typography.bodyMedium)
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_satellite_notifications),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = stringResource(R.string.settings_satellite_notifications_detail),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = optIn,
                    onCheckedChange = { enabled ->
                        if (!enabled) {
                            NotificationPreferences.setSatelliteOptIn(context, false)
                            optIn = false
                        } else if (hasNotificationPermission(context)) {
                            permissionGranted = true
                            NotificationPreferences.setSatelliteOptIn(context, true)
                            optIn = true
                            enqueueImmediatePassCheck(context)
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            NotificationPreferences.setSatelliteOptIn(context, false)
                            optIn = false
                        }
                    },
                )
            }
            if (optIn && !permissionGranted) {
                Text(
                    text = stringResource(R.string.settings_notifications_permission_needed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun SpacerWidth8() {
    androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
}

private fun hasNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED
}

private fun enqueueImmediatePassCheck(context: Context) {
    val request = OneTimeWorkRequestBuilder<SatelliteNotificationWorker>()
        .setConstraints(
            Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
        )
        .build()
    WorkManager.getInstance(context).enqueue(request)
}

private tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
