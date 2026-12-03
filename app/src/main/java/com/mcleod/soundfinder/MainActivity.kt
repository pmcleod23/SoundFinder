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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
                var showSettings by rememberSaveable { mutableStateOf(false) }
                BackHandler(enabled = showSettings) { showSettings = false }
                if (showSettings) {
                    SettingsScreen(resumeTick.intValue, onBack = { showSettings = false })
                } else {
                    MainScreen(resumeTick.intValue, onMenu = { showSettings = true })
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
    }
}

// ---------------------------------------------------------------------------------------------
// Main screen: one big on/off button, plus what the listener is hearing.
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(resumeTick: Int, onMenu: () -> Unit) {
    val context = LocalContext.current
    val running by ListenerService.running.collectAsState()
    val level by ListenerService.level.collectAsState()
    val detections by ListenerService.detections.collectAsState()
    val lastDetection by ListenerService.lastDetection.collectAsState()
    val alarmPlaying by Alarm.playing.collectAsState()
    var status by remember { mutableStateOf("") }

    // Ask for microphone + notification permission together; only the mic is mandatory.
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results[Manifest.permission.RECORD_AUDIO] == true) {
            status = ""
            startListening(context)
        } else {
            status = "Microphone permission denied. Open ☰ > Setup to allow it."
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { TitleWithVersion() },
                actions = {
                    IconButton(onClick = onMenu) { Text("☰", fontSize = 26.sp) }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Setup stays on the main screen until it's done: listening won't work without it.
            val flashScreen = remember(resumeTick) { Prefs.flashScreen(context) }
            val setupDone = remember(resumeTick) { setupComplete(context) }
            if (!setupDone) SetupSection(resumeTick, flashScreen)

            if (alarmPlaying) {
                Button(
                    onClick = { Alarm.stop(context) },
                    modifier = Modifier.fillMaxWidth().height(64.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("I found it - stop alarm", fontSize = 18.sp) }
            }

            Spacer(Modifier.height(8.dp))

            // The big on/off button.
            Button(
                onClick = {
                    if (running) {
                        context.stopService(Intent(context, ListenerService::class.java))
                    } else {
                        Prefs.markAsked(context, Manifest.permission.RECORD_AUDIO)
                        Prefs.markAsked(context, Manifest.permission.POST_NOTIFICATIONS)
                        permissionLauncher.launch(
                            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
                        )
                    }
                },
                shape = CircleShape,
                modifier = Modifier.size(200.dp),
                colors = if (running) ButtonDefaults.buttonColors()
                else ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            ) {
                Text(if (running) "ON" else "OFF", fontSize = 48.sp, fontWeight = FontWeight.Bold)
            }

            Text(
                if (running) "Listening for whistles" else "Tap to start listening",
                style = MaterialTheme.typography.titleMedium
            )
            if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.error)

            if (running) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Mic level", style = MaterialTheme.typography.labelMedium)
                        LinearProgressIndicator(progress = { level }, modifier = Modifier.fillMaxWidth())
                        Text("Whistles detected: $detections")
                        lastDetection?.let {
                            Text("Last: " + DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(it)))
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Settings (opened from ☰): alarm sound, alerts, behaviour, setup, about.
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(resumeTick: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    val alarmPlaying by Alarm.playing.collectAsState()
    val pitch by ListenerService.pitchHz.collectAsState()
    var alarmName by remember { mutableStateOf(Prefs.alarmName(context)) }
    var stopOnPickup by remember { mutableStateOf(Prefs.stopOnPickup(context)) }
    var flashOnAlarm by remember { mutableStateOf(Prefs.flashOnAlarm(context)) }
    var playSound by remember { mutableStateOf(Prefs.playSound(context)) }
    var vibrate by remember { mutableStateOf(Prefs.vibrate(context)) }
    var flashScreen by remember { mutableStateOf(Prefs.flashScreen(context)) }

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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Text("←", fontSize = 24.sp) }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SettingsCard("Alarm sound") {
                Text(alarmName, style = MaterialTheme.typography.bodyLarge)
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
            }

            SettingsCard("Alerts") {
                // The alarm must always do *something*: the last alert still on can't be turned off.
                val outputsOn = listOf(playSound, vibrate, flashOnAlarm, flashScreen).count { it }
                SettingSwitch("Play sound", playSound, enabled = !playSound || outputsOn > 1) {
                    playSound = it; Prefs.setPlaySound(context, it)
                }
                SettingSwitch("Vibrate", vibrate, enabled = !vibrate || outputsOn > 1) {
                    vibrate = it; Prefs.setVibrate(context, it)
                }
                SettingSwitch("Blink flashlight", flashOnAlarm, enabled = !flashOnAlarm || outputsOn > 1) {
                    flashOnAlarm = it; Prefs.setFlashOnAlarm(context, it)
                }
                SettingSwitch("Flash screen white", flashScreen, enabled = !flashScreen || outputsOn > 1) {
                    flashScreen = it; Prefs.setFlashScreen(context, it)
                }
                if (outputsOn == 1) {
                    Text(
                        "At least one alert must stay on.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    if (playSound) "Sound plays at full alarm volume, even on silent. The alarm stops after 30 seconds."
                    else "The alarm stops after 30 seconds.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(onClick = {
                    if (alarmPlaying) Alarm.stop(context) else Alarm.start(context)
                }) { Text(if (alarmPlaying) "Stop test" else "Test alarm") }
            }

            SettingsCard("Behaviour") {
                SettingSwitch("Stop when phone is picked up", stopOnPickup) {
                    stopOnPickup = it; Prefs.setStopOnPickup(context, it)
                }
            }

            SetupSection(resumeTick, flashScreen)

            SettingsCard("About") {
                Text("SoundFinder v${remember { appVersion(context) }}")
                Text(
                    if (pitch != null) "Whistle tone now: $pitch Hz" else "Whistle tone now: -",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "No internet access. Audio is analysed on the phone and never recorded.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------

@Composable
private fun TitleWithVersion() {
    val context = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("SoundFinder", modifier = Modifier.alignByBaseline())
        Text(
            "v${remember { appVersion(context) }}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.alignByBaseline()
        )
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun SettingSwitch(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

private fun startListening(context: Context) {
    // Must be called while the app is on screen: Android 14+ refuses to start a
    // microphone foreground service from the background.
    context.startForegroundService(Intent(context, ListenerService::class.java))
}

/** versionName from the installed APK (set in app/build.gradle.kts), e.g. "1.5". */
private fun appVersion(context: Context): String =
    try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    } catch (_: PackageManager.NameNotFoundException) {
        "?"
    }

private fun displayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
