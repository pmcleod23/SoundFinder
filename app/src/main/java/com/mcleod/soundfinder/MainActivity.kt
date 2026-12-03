package com.mcleod.soundfinder

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mcleod.soundfinder.ui.theme.SoundFinderTheme
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    /** Bumped on every resume so the setup checklist re-checks after Settings / dialogs. */
    private val resumeTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SoundFinderTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    ListenerScreen(resumeTick.intValue, Modifier.padding(innerPadding))
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
    }
}

@Composable
fun ListenerScreen(resumeTick: Int, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val running by ListenerService.running.collectAsState()
    val level by ListenerService.level.collectAsState()
    val pitch by ListenerService.pitchHz.collectAsState()
    val detections by ListenerService.detections.collectAsState()
    val lastDetection by ListenerService.lastDetection.collectAsState()
    val alarmPlaying by Alarm.playing.collectAsState()
    var alarmName by remember { mutableStateOf(Prefs.alarmName(context)) }
    var stopOnPickup by remember { mutableStateOf(Prefs.stopOnPickup(context)) }
    var flashOnAlarm by remember { mutableStateOf(Prefs.flashOnAlarm(context)) }
    var status by remember { mutableStateOf("") }

    // Ask for microphone + notification permission together; only the mic is mandatory.
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results[Manifest.permission.RECORD_AUDIO] == true) {
            status = ""
            startListening(context)
        } else {
            status = "Microphone permission denied. Enable it in Settings > Apps > SoundFinder > Permissions."
        }
    }

    // System sound picker (alarms, ringtones, notifications already on the phone).
    val ringtonePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.getParcelableExtra(
                RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java
            )
            if (uri != null) {
                val name = RingtoneManager.getRingtone(context, uri)?.getTitle(context) ?: "System sound"
                Prefs.setAlarm(context, uri, name)
                alarmName = name
            }
        }
    }

    // Any audio file (Downloads, Music, a voice recording...).
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            // Keep read access after the phone restarts.
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            val name = displayName(context, uri) ?: "Audio file"
            Prefs.setAlarm(context, uri, name)
            alarmName = name
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "SoundFinder",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.alignByBaseline()
            )
            Text(
                "v${remember { appVersion(context) }}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.alignByBaseline()
            )
        }

        // Setup goes first until it's done, then moves to the bottom.
        val setupDone = remember(resumeTick) { setupComplete(context) }
        if (!setupDone) SetupSection(resumeTick)

        if (alarmPlaying) {
            Button(
                onClick = { Alarm.stop(context) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) { Text("I found it - stop alarm") }
        }

        Text(if (running) "Listening" else "Stopped")
        Text("Mic level")
        LinearProgressIndicator(
            progress = { level },
            modifier = Modifier.fillMaxWidth()
        )
        Text(if (pitch != null) "Whistle tone: $pitch Hz" else "Whistle tone: -")
        Text("Whistles detected: $detections", style = MaterialTheme.typography.titleMedium)
        lastDetection?.let {
            Text("Last: " + DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(it)))
        }

        Button(onClick = {
            if (running) {
                context.stopService(Intent(context, ListenerService::class.java))
            } else {
                Prefs.markAsked(context, Manifest.permission.RECORD_AUDIO)
                Prefs.markAsked(context, Manifest.permission.POST_NOTIFICATIONS)
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.RECORD_AUDIO,
                        Manifest.permission.POST_NOTIFICATIONS
                    )
                )
            }
        }) {
            Text(if (running) "Stop listening" else "Start listening")
        }

        if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.error)

        HorizontalDivider()

        Text("Alarm sound", style = MaterialTheme.typography.titleMedium)
        Text(alarmName)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                ringtonePicker.launch(
                    Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALL)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Prefs.alarmUri(context))
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                )
            }) { Text("System sound") }
            OutlinedButton(onClick = { filePicker.launch(arrayOf("audio/*")) }) {
                Text("Audio file")
            }
        }
        if (alarmName != Prefs.BUILT_IN_NAME) {
            OutlinedButton(onClick = {
                Prefs.useBuiltIn(context)
                alarmName = Prefs.BUILT_IN_NAME
            }) { Text("Use built-in \"I'm over here\"") }
        }
        OutlinedButton(onClick = {
            if (alarmPlaying) Alarm.stop(context) else Alarm.start(context)
        }) { Text(if (alarmPlaying) "Stop test" else "Test alarm") }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Stop when phone is picked up", modifier = Modifier.weight(1f))
            Switch(
                checked = stopOnPickup,
                onCheckedChange = {
                    stopOnPickup = it
                    Prefs.setStopOnPickup(context, it)
                }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Blink flashlight during alarm", modifier = Modifier.weight(1f))
            Switch(
                checked = flashOnAlarm,
                onCheckedChange = {
                    flashOnAlarm = it
                    Prefs.setFlashOnAlarm(context, it)
                }
            )
        }
        Text(
            "Plays at full alarm volume, even on silent. Stops after 30 seconds.",
            style = MaterialTheme.typography.bodySmall
        )

        if (setupDone) {
            HorizontalDivider()
            SetupSection(resumeTick)
        }
    }
}

private fun startListening(context: Context) {
    // Must be called while the app is on screen: Android 14+ refuses to start a
    // microphone foreground service from the background.
    context.startForegroundService(Intent(context, ListenerService::class.java))
}

/** versionName from the installed APK (set in app/build.gradle.kts), e.g. "1.4". */
private fun appVersion(context: Context): String =
    try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    } catch (_: PackageManager.NameNotFoundException) {
        "?"
    }

private fun displayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
