package com.mcleod.soundfinder

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val TAKES = 3
private const val TAKE_MS = 3000
/** "Wait…" for this long while the mic settles, then "Now!". */
private const val GET_READY_MS = 400
private const val TAG = "RecordingSetup"

/**
 * "My Recording" setup, shown under the trigger choice in Settings: record 3 takes, check they
 * agree, save the fingerprint. Listening is paused while recording (one mic user at a time) and
 * resumed afterwards.
 */
@Composable
internal fun RecordingSetup() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf(RecordingStore.load(context)) }
    val takes = remember { mutableStateListOf<Array<DoubleArray>>() }
    var recording by remember { mutableStateOf(false) }
    var level by remember { mutableFloatStateOf(0f) }
    var elapsedMs by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var pausedListener by remember { mutableStateOf(false) }
    var micGranted by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micGranted = it }

    // Leaving Settings part-way through: put listening back the way it was.
    DisposableEffect(Unit) {
        onDispose { if (pausedListener) resumeListening(context) }
    }

    fun recordTake() = scope.launch {
        if (ListenerService.running.value) {
            context.stopService(Intent(context, ListenerService::class.java))
            pausedListener = true
            delay(400) // let the listener release the microphone
        }
        recording = true
        message = null
        elapsedMs = 0
        val pcm = withContext(Dispatchers.IO) { captureTake { l, ms -> level = l; elapsedMs = ms } }
        recording = false
        level = 0f
        val sound = withContext(Dispatchers.Default) { pcm?.let { RecordingMatcher.extract(it) } }
        if (sound == null) {
            val loudest = pcm?.let(::loudestDb)
            Log.i(TAG, "No sound found in take: ${pcm?.size} samples, loudest $loudest dBFS")
            message = "Didn't hear anything clear" +
                (loudest?.let { " (loudest: ${it.toInt()} dB)" } ?: "") +
                ". Try again a little louder, in a quiet spot, with a short pause before you start."
            return@launch
        }
        takes += sound
        if (takes.size < TAKES) {
            message = "Take ${takes.size} saved (${seconds(sound)}). Now take ${takes.size + 1}."
            return@launch
        }
        when (val e = withContext(Dispatchers.Default) { RecordingMatcher.enrol(takes.toList()) }) {
            is RecordingMatcher.Enrolment.Retake -> {
                takes.removeAt(e.index)
                message = "Take ${e.index + 1} sounded different from the other two. Record it once more."
            }
            is RecordingMatcher.Enrolment.Ok -> {
                withContext(Dispatchers.IO) { RecordingStore.save(context, e.model) }
                saved = e.model
                takes.clear()
                message = "Saved. Turn listening ON and make your sound to test it."
                if (pausedListener) { pausedListener = false; resumeListening(context) }
            }
        }
    }

    Text(
        "Beta: matching is still being tuned. It may miss your sound or go off for other sounds. " +
            "Whistle and 3 claps are the dependable choices for now.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error
    )
    Text(
        saved?.let {
            "Saved: your sound, about ${String.format(Locale.US, "%.1f", it.seconds)} s " +
                "(spread ${String.format(Locale.US, "%.1f", it.base)})."
        }
            ?: "Not recorded yet.",
        style = MaterialTheme.typography.bodyLarge
    )
    Text(
        "Say your word (or whistle your tune) $TAKES times, the same way each time. Use a quiet room " +
            "and hold the phone about an arm's length away. Each take lasts 3 seconds: wait for " +
            "\"now!\", then say it once. Only a numeric fingerprint is kept on the phone, not the audio.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    when {
        !micGranted -> Button3D(onClick = { askMic.launch(Manifest.permission.RECORD_AUDIO) }) {
            Text("Allow microphone")
        }
        recording -> {
            Text(
                if (elapsedMs < GET_READY_MS) "Take ${takes.size + 1} of $TAKES: wait…"
                else "Take ${takes.size + 1} of $TAKES: now! (${"%.1f".format(Locale.US, (TAKE_MS - elapsedMs) / 1000.0)} s)",
                style = MaterialTheme.typography.titleSmall,
                color = if (elapsedMs < GET_READY_MS) MaterialTheme.colorScheme.onSurfaceVariant else OnGreen
            )
            LinearProgressIndicator(
                progress = { level },
                modifier = Modifier.fillMaxWidth().height(10.dp),
                color = OnGreen,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                strokeCap = StrokeCap.Round,
                gapSize = 0.dp,
                drawStopIndicator = {}
            )
        }
        else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button3D(onClick = { recordTake() }) {
                Text(
                    if (saved != null && takes.isEmpty()) "Record again"
                    else "Record take ${takes.size + 1} of $TAKES"
                )
            }
            if (saved != null && takes.isEmpty()) {
                Button3D(onClick = {
                    RecordingStore.delete(context)
                    saved = null
                    message = "Recording deleted."
                }) { Text("Delete") }
            }
        }
    }
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

/**
 * Recent sounds' scores for tuning (main-screen mic tile): distance from the recording in
 * "spreads" (how far apart your own takes were), newest first. Lower = closer; the alarm goes
 * off at [limit] or below. "len" = wrong length, not compared.
 */
@Composable
internal fun MatchReadout(recent: List<Double>, limit: Double) {
    Text(
        "Match scores (lower = closer, alarm at ${String.format(Locale.US, "%.2f", limit)} or less):",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Text(
        if (recent.isEmpty()) "none yet"
        else recent.joinToString("   ") { if (it.isInfinite()) "len" else String.format(Locale.US, "%.2f", it) },
        style = MaterialTheme.typography.bodyMedium,
        color = if (recent.firstOrNull()?.let { it <= limit } == true) OnGreen else MaterialTheme.colorScheme.onSurface
    )
}

/** Loudest 32 ms stretch of a take, in dBFS (shown when a take fails). */
private fun loudestDb(pcm: ShortArray): Double {
    var best = -120.0
    var i = 0
    while (i + 512 <= pcm.size) {
        var sum = 0.0
        for (k in i until i + 512) { val s = pcm[k] / 32768.0; sum += s * s }
        best = maxOf(best, 20 * kotlin.math.log10(kotlin.math.sqrt(sum / 512).coerceAtLeast(1e-6)))
        i += 256
    }
    return best
}

private fun seconds(sound: Array<DoubleArray>) =
    String.format(Locale.US, "%.1f s", sound.size * FeatureExtractor.HOP / 16_000.0)

private fun resumeListening(context: Context) {
    try {
        context.startForegroundService(Intent(context, ListenerService::class.java))
    } catch (e: Exception) {
        // Android refuses to start the mic from the background; the user taps ON again.
        Log.w(TAG, "Couldn't resume listening", e)
    }
}

/**
 * Records one take of TAKE_MS with the same mic settings as the listener. The whole take is
 * analysed afterwards (RecordingMatcher.extract). Returns null if the mic couldn't be opened.
 */
@SuppressLint("MissingPermission") // checked by the caller's UI
private fun captureTake(onProgress: (level: Float, elapsedMs: Int) -> Unit): ShortArray? {
    val rate = ListenerService.SAMPLE_RATE
    val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    val record = AudioRecord(
        MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, 4096) * 2
    )
    if (record.state != AudioRecord.STATE_INITIALIZED) { record.release(); return null }
    val out = ShortArray(rate * TAKE_MS / 1000)
    var len = 0
    val block = ShortArray(1024)
    try {
        record.startRecording()
        while (len < out.size) {
            val n = record.read(block, 0, minOf(block.size, out.size - len))
            if (n <= 0) break
            System.arraycopy(block, 0, out, len, n)
            len += n
            var sum = 0.0
            for (k in 0 until n) { val s = block[k] / 32768.0; sum += s * s }
            val db = 20 * kotlin.math.log10(kotlin.math.sqrt(sum / n).coerceAtLeast(1e-6))
            onProgress(((db + 60) / 60).coerceIn(0.0, 1.0).toFloat(), len * 1000 / rate)
        }
    } finally {
        try { record.stop() } catch (_: IllegalStateException) { }
        record.release()
    }
    return out.copyOf(len)
}
