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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.mutableFloatStateOf
import kotlin.math.roundToInt
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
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
        ListenerService.appVisible = true
    }

    override fun onPause() {
        ListenerService.appVisible = false
        super.onPause()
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
      // Centre the content in the space below the title bar when it fits; scroll when it doesn't
      // (e.g. while the Setup card is showing). The min height makes vertical centring work
      // inside a scrolling column, whose height would otherwise be unbounded.
      BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(padding)) {
        val viewport = maxHeight
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = viewport)
                // Extra bottom room so the cards' shadows aren't clipped at the screen edge.
                .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
        ) {
            // Setup stays on the main screen until it's done: listening won't work without it.
            val flashScreen = remember(resumeTick) { Prefs.flashScreen(context) }
            val trigger = remember(resumeTick) { Prefs.trigger(context) }
            var sensitivity by remember { mutableFloatStateOf(Prefs.sensitivity(context).toFloat()) }
            val setupDone = remember(resumeTick) { setupComplete(context) }
            if (!setupDone) SetupSection(resumeTick, flashScreen)

            if (alarmPlaying) {
                FoundButton3D("I found it - stop alarm", height = 64.dp, fontSize = 20.sp) { Alarm.stop(context) }

            }

            // The big on/off button.
            PowerButton(on = running) {
                if (running) {
                    context.stopService(Intent(context, ListenerService::class.java))
                } else {
                    Prefs.markAsked(context, Manifest.permission.RECORD_AUDIO)
                    Prefs.markAsked(context, Manifest.permission.POST_NOTIFICATIONS)
                    permissionLauncher.launch(
                        arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
                    )
                }
            }

            Text(
                when {
                    !running -> "Tap to start listening"
                    trigger == Prefs.Trigger.CLAP -> "Listening for 3 claps"
                    trigger == Prefs.Trigger.RECORDING -> "Listening for your recording (beta)"
                    else -> "Listening for whistles"
                },
                style = MaterialTheme.typography.titleMedium
            )
            if (trigger == Prefs.Trigger.RECORDING && !remember(resumeTick) { RecordingStore.exists(context) }) {
                Text("Record your sound first: ☰ → Listen for → My Recording.",
                    color = MaterialTheme.colorScheme.error)
            }
            if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.error)

            // Where a sound has to reach on the mic bar (same -60..0 dBFS scale as the bar).
            val thresholdFraction =
                ((SensitivityMap.minLevelDb(trigger, sensitivity.toDouble()) + 60.0) / 60.0).toFloat().coerceIn(0f, 1f)

            if (running) {
                DepthCard {
                    Text("Mic level", style = MaterialTheme.typography.labelLarge)
                    Box(modifier = Modifier.fillMaxWidth().height(18.dp), contentAlignment = Alignment.CenterStart) {
                        LinearProgressIndicator(
                            progress = { level },
                            modifier = Modifier.fillMaxWidth().height(10.dp),
                            color = if (level >= thresholdFraction) OnGreen else OnGreen.copy(alpha = 0.55f),
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            strokeCap = StrokeCap.Round,
                            gapSize = 0.dp,
                            drawStopIndicator = {}
                        )
                        // Threshold marker: sounds must pass this line to count.
                        ThresholdMarker(thresholdFraction)
                    }
                    Text("Times heard: $detections")
                    if (trigger == Prefs.Trigger.RECORDING) {
                        val recent by ListenerService.recentSpreads.collectAsState()
                        MatchReadout(recent, RecordingMatcher.limitSpreads(sensitivity.toDouble()))
                    }
                    lastDetection?.let {
                        Text("Last: " + DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(it)))
                    }
                }
            }

            DepthCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Mic sensitivity", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                    Text(
                        "${(sensitivity * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Slider(
                    value = sensitivity,
                    onValueChange = { sensitivity = it },
                    // Save once the finger lifts, so the listener rebuilds its detectors once.
                    onValueChangeFinished = { Prefs.setSensitivity(context, sensitivity.toDouble()) },
                    thumb = { Knob() },
                    track = { state ->
                        SliderDefaults.Track(
                            sliderState = state,
                            colors = SliderDefaults.colors(
                                activeTrackColor = OnGreen,
                                inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            thumbTrackGapSize = 0.dp, // knob sits on a continuous track
                            drawStopIndicator = null
                        )
                    }
                )
                Row {
                    Text("Fewer false alarms", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Text("Hears quieter sounds", style = MaterialTheme.typography.bodySmall)
                }
                if (running) {
                    Text(
                        "The white line on the mic bar shows how loud a sound must be.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
    var trigger by remember { mutableStateOf(Prefs.trigger(context)) }
    var pauseInUse by remember { mutableStateOf(Prefs.pauseWhenInUse(context)) }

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
                // Room around the lifted cards so their shadows aren't clipped.
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            SettingsCard("Listen for") {
                ChoiceRow("Whistle", "One steady note for about half a second",
                    selected = trigger == Prefs.Trigger.WHISTLE) {
                    trigger = Prefs.Trigger.WHISTLE; Prefs.setTrigger(context, trigger)
                }
                ChoiceRow("3 claps", "Clap-clap-clap, evenly, within about 2 seconds",
                    selected = trigger == Prefs.Trigger.CLAP) {
                    trigger = Prefs.Trigger.CLAP; Prefs.setTrigger(context, trigger)
                }
                ChoiceRow("My Recording (beta)", "A word or whistled tune you record yourself",
                    selected = trigger == Prefs.Trigger.RECORDING) {
                    trigger = Prefs.Trigger.RECORDING; Prefs.setTrigger(context, trigger)
                }
                if (trigger == Prefs.Trigger.RECORDING) RecordingSetup()
                Text("Sensitivity is set with the slider on the main screen. " +
                        "Changes apply straight away, even while listening.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SettingsCard("Alarm sound") {
                Text(alarmName, style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button3D(onClick = {
                        ringtonePicker.launch(
                            Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALL)
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Prefs.alarmUri(context))
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                        )
                    }) { Text("System sound") }
                    Button3D(onClick = { filePicker.launch(arrayOf("audio/*")) }) {
                        Text("Audio file")
                    }
                }
                if (alarmName != Prefs.BUILT_IN_NAME) {
                    Button3D(onClick = {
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
                Button3D(onClick = {
                    if (alarmPlaying) Alarm.stop(context) else Alarm.start(context)
                }) { Text(if (alarmPlaying) "Stop test" else "Test alarm") }
            }

            SettingsCard("Behaviour") {
                SettingSwitch("Stop when phone is picked up", stopOnPickup) {
                    stopOnPickup = it; Prefs.setStopOnPickup(context, it)
                }
                SettingSwitch("Pause while I'm using the phone", pauseInUse) {
                    pauseInUse = it; Prefs.setPauseWhenInUse(context, it)
                }
                Text(
                    "Stops videos and music on the phone from setting off the alarm. " +
                        "Listening resumes when the screen locks. SoundFinder keeps listening " +
                        "while it's open, so you can test it.",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            SetupSection(resumeTick, flashScreen)

            SettingsCard("About") {
                Text("SoundFinder v${remember { appVersion(context) }}")
                Text(
                    if (pitch != null) "Whistle tone now: $pitch Hz" else "Whistle tone now: -",
                    style = MaterialTheme.typography.bodySmall
                )
                UpdateSection(remember { appVersion(context) })
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Main-screen graphics with depth.
// ---------------------------------------------------------------------------------------------

internal val OnGreen = Color(0xFF2E9E44)
internal val OnGreenLight = Color(0xFF7BE08E)
internal val OnGreenDark = Color(0xFF145A24)
/** The app icon's orange (ic_launcher_background.xml #F57C00). */
internal val IconOrange = Color(0xFFF57C00)
internal val OffRed = Color(0xFFD32F2F)
internal val OffRedLight = Color(0xFFFF8A80)
internal val OffRedDark = Color(0xFF7F1414)

/**
 * A domed, 3D-looking round button: drop shadow underneath, a radial gradient lit from the
 * top-left, a darker rim, and a soft gloss highlight. Pressing it sinks it slightly (smaller,
 * less shadow) like a physical button.
 */
@Composable
private fun PowerButton(on: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, label = "press")
    val elevation by animateDpAsState(if (pressed) 6.dp else 18.dp, label = "shadow")
    val base by animateColorAsState(if (on) OnGreen else OffRed, label = "base")
    val light by animateColorAsState(if (on) OnGreenLight else OffRedLight, label = "light")
    val dark by animateColorAsState(if (on) OnGreenDark else OffRedDark, label = "dark")
    val sizePx = with(LocalDensity.current) { 200.dp.toPx() }

    // Water ripple: each tap sends WAVES rings outward from the dome's edge, like a stone
    // dropped in a pond. Rings take the button's (new) colour, thin out and fade as they spread.
    var taps by remember { mutableIntStateOf(0) }
    val wave = remember { Animatable(1f) }
    LaunchedEffect(taps) {
        if (taps == 0) return@LaunchedEffect
        wave.snapTo(0f)
        wave.animateTo(1f, tween(RIPPLE_MS, easing = LinearEasing))
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            // Drawn before size/clip so the rings can spread beyond the button.
            .drawBehind {
                val edge = size.minDimension / 2f
                for (i in 0 until WAVES) {
                    // Stagger the rings; each one travels over the same distance.
                    val t = ((wave.value * (1f + WAVE_GAP * (WAVES - 1))) - i * WAVE_GAP).coerceIn(0f, 1f)
                    if (t <= 0f || t >= 1f) continue
                    val eased = 1f - (1f - t) * (1f - t) // fast at first, slowing like a real wave
                    drawCircle(
                        color = base.copy(alpha = 0.55f * (1f - t)),
                        radius = edge + eased * edge * 0.9f,
                        style = Stroke(width = (10f - 8f * t).dp.toPx())
                    )
                }
            }
            .size(200.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(elevation, CircleShape, ambientColor = dark, spotColor = dark)
            .clip(CircleShape)
            // Body: lit from the top-left, falling off to a dark rim.
            .background(
                Brush.radialGradient(
                    0.0f to light,
                    0.55f to base,
                    1.0f to dark,
                    center = Offset(sizePx * 0.38f, sizePx * 0.32f),
                    radius = sizePx * 0.85f
                )
            )
            // Thin bright edge so the dome reads as raised against dark backgrounds too.
            .border(2.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), dark)), CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = Color.White),
                role = Role.Button,
                onClickLabel = if (on) "Stop listening" else "Start listening",
                onClick = { taps++; onClick() }
            )
    ) {
        // Gloss highlight across the upper part of the dome.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 14.dp)
                .size(width = 130.dp, height = 70.dp)
                .clip(RoundedCornerShape(50))
                .background(
                    Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.40f), Color.White.copy(alpha = 0f))
                    )
                )
        )
        Text(
            if (on) "ON" else "OFF",
            fontSize = 52.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White,
            style = TextStyle(
                shadow = Shadow(color = Color.Black.copy(alpha = 0.45f), offset = Offset(0f, 4f), blurRadius = 8f)
            )
        )
    }
}

private const val RIPPLE_MS = 1600
private const val WAVES = 3
private const val WAVE_GAP = 0.22f

/**
 * Round grey slider knob with the same lighting as the ON/OFF dome: drop shadow, radial
 * gradient lit from the top-left, darker rim, and a small gloss highlight.
 */
@Composable
internal fun Knob(size: Dp = 30.dp) {
    val px = with(LocalDensity.current) { size.toPx() }
    Box(
        modifier = Modifier
            .size(size)
            .shadow(size / 5, CircleShape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    0.0f to Color(0xFFF5F5F5),
                    0.55f to Color(0xFFB0B0B0),
                    1.0f to Color(0xFF5E5E5E),
                    center = Offset(px * 0.38f, px * 0.30f),
                    radius = px * 0.9f
                )
            )
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.6f), Color(0xFF424242))), CircleShape)
    ) {
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = size / 10)
                .size(width = size * 0.6f, height = size * 0.3f)
                .clip(RoundedCornerShape(50))
                .background(
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.7f), Color.White.copy(alpha = 0f)))
                )
        )
    }
}

/**
 * A raised 3D toggle to match the cards and knob: a pill-shaped track with a drop shadow and a
 * top-lit gradient (green when on, grey when off), and the grey 3D [Knob] sliding across it.
 */
@Composable
internal fun Switch3D(checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val trackW = 56.dp
    val trackH = 32.dp
    val knob = 26.dp
    val inset = (trackH - knob) / 2
    val knobX by animateDpAsState(if (checked) trackW - knob - inset else inset, label = "knob")
    val top by animateColorAsState(if (checked) OnGreenLight else Color(0xFFD6D6D6), label = "top")
    val bottom by animateColorAsState(if (checked) OnGreenDark else Color(0xFF8A8A8A), label = "bottom")
    val pill = RoundedCornerShape(50)

    Box(
        modifier = Modifier
            .size(trackW, trackH)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .shadow(4.dp, pill)
            .clip(pill)
            .background(Brush.verticalGradient(listOf(top, bottom)))
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.5f), Color.Black.copy(alpha = 0.25f))), pill)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        contentAlignment = Alignment.CenterStart
    ) {
        // Lambda offset: the knob moves each frame without recomposing the whole switch.
        Box(Modifier.offset { IntOffset(knobX.roundToPx(), 0) }) { Knob(knob) }
    }
}

/**
 * 3D radio button: a raised grey socket (same lighting as [Knob]) that shows a glossy green
 * dome when selected, which grows in/out when the choice changes. Display only: the whole row
 * is the touch target (see [ChoiceRow]).
 */
@Composable
internal fun Radio3D(selected: Boolean, size: Dp = 26.dp) {
    val px = with(LocalDensity.current) { size.toPx() }
    val dot by animateFloatAsState(if (selected) 1f else 0f, label = "dot")
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .shadow(size / 6, CircleShape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    0.0f to Color(0xFFF2F2F2),
                    0.6f to Color(0xFFBDBDBD),
                    1.0f to Color(0xFF6E6E6E),
                    center = Offset(px * 0.38f, px * 0.30f),
                    radius = px * 0.9f
                )
            )
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.6f), Color(0xFF424242))), CircleShape)
    ) {
        if (dot > 0f) {
            val innerPx = px * 0.55f
            Box(
                Modifier
                    .size(size * 0.55f)
                    .graphicsLayer { scaleX = dot; scaleY = dot }
                    .shadow(2.dp, CircleShape, ambientColor = OnGreenDark, spotColor = OnGreenDark)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            0.0f to OnGreenLight,
                            0.55f to OnGreen,
                            1.0f to OnGreenDark,
                            center = Offset(innerPx * 0.38f, innerPx * 0.30f),
                            radius = innerPx * 0.9f
                        )
                    )
            )
        }
    }
}

/**
 * Raised 3D push button: a grey pill lit from the top (same palette as [Knob]) with a drop
 * shadow and a light top edge. Pressing sinks it (slightly smaller, shadow tightens).
 */
@Composable
internal fun Button3D(onClick: () -> Unit, content: @Composable () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, label = "press")
    val elevation by animateDpAsState(if (pressed) 1.dp else 5.dp, label = "shadow")
    val pill = RoundedCornerShape(50)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 44.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(elevation, pill, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(pill)
            .background(Brush.verticalGradient(listOf(Color(0xFFF4F4F4), Color(0xFFB8B8B8))))
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.8f), Color(0xFF7A7A7A))), pill)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = Color.Black),
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        // Dark text on the light grey pill in both light and dark themes.
        CompositionLocalProvider(
            LocalContentColor provides Color(0xFF212121),
            LocalTextStyle provides MaterialTheme.typography.labelLarge
        ) { content() }
    }
}

/**
 * Big raised red "I found it" button: red pill lit from the top (same palette as the OFF dome),
 * strong drop shadow, a gloss band across the top half and bold white text. Sinks when pressed.
 */
@Composable
internal fun FoundButton3D(
    label: String,
    height: Dp,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, label = "press")
    val elevation by animateDpAsState(if (pressed) 3.dp else 12.dp, label = "shadow")
    val pill = RoundedCornerShape(50)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(elevation, pill, ambientColor = OffRedDark, spotColor = OffRedDark)
            .clip(pill)
            .background(Brush.verticalGradient(0.0f to OffRedLight, 0.45f to OffRed, 1.0f to OffRedDark))
            .border(1.5.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.55f), OffRedDark)), pill)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = Color.White),
                role = Role.Button,
                onClick = onClick
            )
    ) {
        // Gloss across the upper half.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 3.dp, start = 16.dp, end = 16.dp)
                .fillMaxWidth()
                .height(height * 0.42f)
                .clip(pill)
                .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.35f), Color.White.copy(alpha = 0f))))
        )
        Text(
            label,
            color = Color.White,
            fontSize = fontSize,
            fontWeight = FontWeight.ExtraBold,
            style = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 3f), 6f))
        )
    }
}

/** A short white tick with a dark outline at [fraction] across its parent, centred vertically. */
@Composable
private fun ThresholdMarker(fraction: Float) {
    androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxWidth().height(18.dp)) {
        val x = size.width * fraction
        drawLine(Color.Black.copy(alpha = 0.5f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 5.dp.toPx(), cap = StrokeCap.Round)
        drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
    }
}

/** A card that sits up off the page: soft shadow, rounded corners, a subtle top-lit gradient. */
@Composable
internal fun DepthCard(content: @Composable ColumnScope.() -> Unit) {
    val top = MaterialTheme.colorScheme.surfaceContainerHighest
    val bottom = MaterialTheme.colorScheme.surfaceContainerLow
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(10.dp, RoundedCornerShape(24.dp))
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.verticalGradient(listOf(top, bottom)))
            .border(
                1.dp,
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.25f), Color.Transparent)),
                RoundedCornerShape(24.dp)
            )
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content
    )
}

// ---------------------------------------------------------------------------------------------

@Composable
private fun TitleWithVersion() {
    val context = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            buildAnnotatedString {
                append("Sound")
                // Same orange as the app icon's background (ic_launcher_background.xml).
                withStyle(SpanStyle(color = IconOrange)) { append("Finder") }
            },
            modifier = Modifier.alignByBaseline()
        )
        Text(
            "by DeadCritter",
            style = MaterialTheme.typography.bodyMedium,
            fontStyle = FontStyle.Italic,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.alignByBaseline()
        )
        Text(
            "v${remember { appVersion(context) }}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.alignByBaseline()
        )
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    DepthCard {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

@Composable
private fun ChoiceRow(title: String, detail: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Radio3D(selected = selected)
        Column(modifier = Modifier.padding(start = 12.dp)) {
            // Font padding on + no clipping: the phone's font draws descenders (the tail of a
            // "y") below the line box Compose reserves, and the last line was being cut off.
            Text(title, style = MaterialTheme.typography.bodyLarge.withFullDescenders(), overflow = TextOverflow.Visible)
            Text(detail, style = MaterialTheme.typography.bodySmall.withFullDescenders(), overflow = TextOverflow.Visible)
        }
    }
}

/** Reserves the font's full height (including descenders) instead of the trimmed line box. */
private fun TextStyle.withFullDescenders() =
    copy(platformStyle = PlatformTextStyle(includeFontPadding = true))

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
        Switch3D(checked = checked, onCheckedChange = onChange, enabled = enabled)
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
