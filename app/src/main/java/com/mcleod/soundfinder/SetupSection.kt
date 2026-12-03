package com.mcleod.soundfinder

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Whether every checkable setup item is done (Samsung's sleeping list can't be checked). */
fun setupComplete(context: Context): Boolean =
    granted(context, Manifest.permission.RECORD_AUDIO) &&
        granted(context, Manifest.permission.POST_NOTIFICATIONS) &&
        batteryUnrestricted(context) &&
        (!Prefs.flashScreen(context) || fullScreenAllowed(context))

/**
 * Setup checklist. `resumeTick` changes every time the app returns to the foreground,
 * so the ticks refresh after the user comes back from a system dialog or Settings.
 */
@Composable
fun SetupSection(resumeTick: Int, flashScreen: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val fullScreenOk = remember(resumeTick) { fullScreenAllowed(context) }
    val micOk = remember(resumeTick) { granted(context, Manifest.permission.RECORD_AUDIO) }
    val notifOk = remember(resumeTick) { granted(context, Manifest.permission.POST_NOTIFICATIONS) }
    val batteryOk = remember(resumeTick) { batteryUnrestricted(context) }
    val isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    // Asks without starting the listener (the Start button does that).
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    fun requestOrOpenSettings(permission: String) {
        // Android stops showing the prompt after two refusals; Settings is the only way then.
        val activity = context as? android.app.Activity
        val canAsk = activity?.shouldShowRequestPermissionRationale(permission) == true ||
            !Prefs.wasAsked(context, permission)
        if (canAsk) {
            Prefs.markAsked(context, permission)
            permissionLauncher.launch(arrayOf(permission))
        } else {
            openAppSettings(context)
        }
    }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Setup", style = MaterialTheme.typography.titleMedium)

            SetupRow(
                done = micOk,
                title = "Microphone",
                detail = "Needed to hear your whistle. Audio never leaves the phone.",
                action = "Allow"
            ) { requestOrOpenSettings(Manifest.permission.RECORD_AUDIO) }

            SetupRow(
                done = notifOk,
                title = "Notifications",
                detail = "Shows \"Listening\" and the \"I found it\" button.",
                action = "Allow"
            ) { requestOrOpenSettings(Manifest.permission.POST_NOTIFICATIONS) }

            SetupRow(
                done = batteryOk,
                title = "Battery: Unrestricted",
                detail = "Stops Android pausing the listener to save battery.",
                action = "Allow"
            ) { requestUnrestrictedBattery(context) }

            if (flashScreen) {
                SetupRow(
                    done = fullScreenOk,
                    title = "Full-screen alerts",
                    detail = "Lets the flashing screen appear over the lock screen.",
                    action = "Allow"
                ) { requestFullScreen(context) }
            }

            if (isSamsung) {
                SetupRow(
                    done = null,
                    title = "Samsung: Never sleeping apps",
                    detail = "Settings > Battery > Background usage limits > " +
                        "Never sleeping apps > + > SoundFinder. (The app can't check this one.)",
                    action = null
                ) { }
            }

            Text("Tips", style = MaterialTheme.typography.titleSmall)
            Text(
                "- Whistle one steady note for about a second.\n" +
                    "- After the phone restarts, open SoundFinder and tap Start listening again; " +
                    "Android doesn't allow microphone apps to start themselves.\n" +
                    "- Samsung Auto Blocker can be turned back on after installing; " +
                    "SoundFinder keeps working.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

/** done: true = tick, false = needs action, null = can't be checked. */
@Composable
private fun SetupRow(
    done: Boolean?,
    title: String,
    detail: String,
    action: String?,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            when (done) { true -> "✓"; false -> "✗"; null -> "•" },
            color = when (done) {
                true -> MaterialTheme.colorScheme.primary
                false -> MaterialTheme.colorScheme.error
                null -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(end = 12.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        if (done == false && action != null) {
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}

private fun granted(context: Context, permission: String) =
    context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

private fun batteryUnrestricted(context: Context) =
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

@SuppressLint("BatteryLife") // sideloaded app; the Play Store policy on this intent doesn't apply
private fun requestUnrestrictedBattery(context: Context) {
    context.startActivity(
        Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        )
    )
}

/** Android 14+: full-screen intents need the user's OK unless the app is a phone/alarm app. */
private fun fullScreenAllowed(context: Context) =
    context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

private fun requestFullScreen(context: Context) {
    context.startActivity(
        Intent(
            Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
            Uri.parse("package:${context.packageName}")
        )
    )
}

private fun openAppSettings(context: Context) {
    context.startActivity(
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )
    )
}
