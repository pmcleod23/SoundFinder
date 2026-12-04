package com.mcleod.soundfinder

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Foreground service that owns the microphone.
 *
 * Captures audio continuously, publishes a live input level, and runs the chosen
 * detector (whistle or 3 claps) on each frame. A detection starts the alarm.
 */
class ListenerService : Service() {

    companion object {
        private const val TAG = "ListenerService"
        private const val CHANNEL_ID = "listening"
        private const val NOTIFICATION_ID = 1
        const val ACTION_STOP = "com.mcleod.soundfinder.action.STOP"

        /** 16 kHz mono covers whistles (roughly 1-4 kHz) with headroom (Nyquist = 8 kHz). */
        const val SAMPLE_RATE = 16_000
        const val FRAME_SIZE = 1024 // ~64 ms per frame at 16 kHz

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        /** Input level, 0..1, mapped from -60 dBFS..0 dBFS. */
        private val _level = MutableStateFlow(0f)
        val level: StateFlow<Float> = _level.asStateFlow()

        /** Pitch of the current frame if it looks like a whistle, else null. */
        private val _pitchHz = MutableStateFlow<Int?>(null)
        val pitchHz: StateFlow<Int?> = _pitchHz.asStateFlow()

        /** Confirmed whistles since the app process started. */
        private val _detections = MutableStateFlow(0)
        val detections: StateFlow<Int> = _detections.asStateFlow()

        private val _lastDetection = MutableStateFlow<Long?>(null)
        val lastDetection: StateFlow<Long?> = _lastDetection.asStateFlow()

        /**
         * "My Recording": how close the last sound was, as distance / threshold (1.0 or less
         * sets off the alarm; Infinity = wrong length). Null until a sound is heard.
         */
        private val _lastMatch = MutableStateFlow<Double?>(null)
        val lastMatch: StateFlow<Double?> = _lastMatch.asStateFlow()

        /** "My Recording": the last 8 sounds' distances in spreads, newest first (for tuning). */
        private val _recentSpreads = MutableStateFlow<List<Double>>(emptyList())
        val recentSpreads: StateFlow<List<Double>> = _recentSpreads.asStateFlow()

        /** True while detection is paused because the phone is being used. */
        private val _paused = MutableStateFlow(false)
        val paused: StateFlow<Boolean> = _paused.asStateFlow()

        /** Set by MainActivity: while SoundFinder itself is on screen, keep listening (for testing). */
        @Volatile var appVisible = false

        /** Re-check "in use" every 8 frames (~0.5 s): screen/lock state changes slowly. */
        private const val IN_USE_CHECK_FRAMES = 8
    }

    private var framesSinceCheck = IN_USE_CHECK_FRAMES

    private var sensitivity = SensitivityMap.DEFAULT
    private var detector = SensitivityMap.whistleDetector(sensitivity, SAMPLE_RATE, FRAME_SIZE)
    private var clapDetector = ClapDetector(SAMPLE_RATE, sensitivity)
    private var recordingDetector: RecordingDetector? = null
    private var recordingGeneration = -1
    /** Trigger in use; read from settings each frame so a change applies without restarting. */
    private var trigger = Prefs.Trigger.WHISTLE

    @Volatile private var active = false
    private var captureThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        // Must call startForeground() promptly after startForegroundService(), with the
        // microphone type declared in the manifest, or Android stops the app.
        trigger = Prefs.trigger(this)
        sensitivity = Prefs.sensitivity(this)
        resetDetectors()
        createNotificationChannel()
        startForeground(
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        )
        startCapture()

        // NOT_STICKY: a microphone service can't be restarted from the background on
        // Android 14+, so a system restart would fail anyway. The user restarts it in the app.
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission") // checked explicitly below
    private fun startCapture() {
        if (active) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "RECORD_AUDIO not granted; stopping")
            stopSelf()
            return
        }

        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        // VOICE_RECOGNITION: tuned for raw-ish input (no aggressive noise suppression / AGC
        // on most devices), which keeps a whistle's pure tone intact for detection.
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            max(minBuffer, FRAME_SIZE * 2) * 2
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "AudioRecord failed to initialise")
            record.release()
            stopSelf()
            return
        }

        active = true
        _running.value = true

        captureThread = Thread({
            val frame = ShortArray(FRAME_SIZE)
            try {
                record.startRecording()
                while (active) {
                    val n = record.read(frame, 0, frame.size)
                    if (n > 0) processBuffer(frame, n)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Capture loop failed", e)
            } finally {
                try { record.stop() } catch (_: IllegalStateException) { }
                record.release()
            }
        }, "mic-capture").apply { start() }
    }

    /** Called ~15 times a second with one frame of 16-bit PCM. */
    private fun processBuffer(frame: ShortArray, n: Int) {
        var sumSquares = 0.0
        for (i in 0 until n) {
            val s = frame[i] / 32768.0
            sumSquares += s * s
        }
        val rms = sqrt(sumSquares / n)
        val dbfs = 20 * log10(rms.coerceAtLeast(1e-6))
        _level.value = ((dbfs + 60) / 60).coerceIn(0.0, 1.0).toFloat()

        // While the alarm sounds, the mic hears it; don't analyse, or the alarm could
        // re-trigger itself.
        if (Alarm.playing.value) {
            _pitchHz.value = null
            return
        }

        // Pause while the phone is in use (screen on and unlocked): videos, music and games
        // played through the speaker are full of whistle-like tones and clap-like hits, and
        // a phone in your hand isn't lost. SoundFinder's own screen is exempt so it can be tested.
        if (++framesSinceCheck >= IN_USE_CHECK_FRAMES) {
            framesSinceCheck = 0
            val nowPaused = Prefs.pauseWhenInUse(this) && !appVisible && phoneInUse()
            if (nowPaused != _paused.value) {
                _paused.value = nowPaused
                // Start fresh either way, so half a pattern heard before can't complete after.
                resetDetectors()
                Log.i(TAG, if (nowPaused) "Paused: phone in use" else "Resumed listening")
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
            }
        }
        if (_paused.value) {
            _pitchHz.value = null
            return
        }

        // Pick up Settings changes (in-memory reads; cheap at 15 per second).
        val wanted = Prefs.trigger(this)
        if (wanted != trigger) {
            trigger = wanted
            resetDetectors()
            _pitchHz.value = null
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
        }
        val sens = Prefs.sensitivity(this)
        if (sens != sensitivity) {
            sensitivity = sens
            resetDetectors()
        }

        val detected = when (trigger) {
            Prefs.Trigger.WHISTLE -> {
                val hit = detector.process(frame, n)
                val info = detector.lastFrame
                _pitchHz.value = if (info.tonal) info.pitchHz.toInt() else null
                if (hit) Log.i(TAG, "Whistle detected at ~${info.pitchHz.toInt()} Hz")
                hit
            }
            Prefs.Trigger.CLAP -> {
                val hit = clapDetector.process(frame, n)
                if (hit) Log.i(TAG, "Three claps detected")
                hit
            }
            Prefs.Trigger.RECORDING -> {
                _pitchHz.value = null
                if (RecordingStore.generation.value != recordingGeneration) resetDetectors()
                val d = recordingDetector
                if (d == null) false else {
                    val before = d.soundsHeard
                    val hit = d.process(frame, n)
                    if (d.soundsHeard != before) {
                        _lastMatch.value = d.lastRatio
                        d.lastSpreads?.let { s -> _recentSpreads.value = (listOf(s) + _recentSpreads.value).take(8) }
                    }
                    if (hit) Log.i(TAG, "Recording heard (ratio ${d.lastRatio})")
                    hit
                }
            }
        }
        if (detected) {
            _detections.value += 1
            _lastDetection.value = System.currentTimeMillis()
            Alarm.start(this)
        }
    }

    /** Fresh detectors with the current sensitivity (also clears any half-heard pattern). */
    private fun resetDetectors() {
        detector = SensitivityMap.whistleDetector(sensitivity, SAMPLE_RATE, FRAME_SIZE)
        clapDetector = ClapDetector(SAMPLE_RATE, sensitivity)
        // Reload the saved recording (cheap: a few KB) so a re-record applies straight away.
        recordingGeneration = RecordingStore.generation.value
        recordingDetector = if (trigger == Prefs.Trigger.RECORDING) {
            RecordingStore.load(this)?.let { RecordingDetector(it, sensitivity, SAMPLE_RATE) }
        } else null
    }

    /** Screen on and past the lock screen. */
    private fun phoneInUse(): Boolean =
        getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked

    override fun onDestroy() {
        _paused.value = false
        active = false
        captureThread?.join(500)
        captureThread = null
        _running.value = false
        _level.value = 0f
        _pitchHz.value = null
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID, "Listening", NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Shown while SoundFinder is listening" }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, ListenerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("SoundFinder is listening")
            .setContentText(
                when {
                    _paused.value -> "Paused while you're using the phone"
                    trigger == Prefs.Trigger.CLAP -> "Clap 3 times to find your phone"
                    trigger == Prefs.Trigger.RECORDING && recordingDetector == null ->
                        "Record your sound in Settings to use My Recording"
                    trigger == Prefs.Trigger.RECORDING -> "Make your recorded sound to find your phone"
                    else -> "Whistle to find your phone"
                }
            )
            .setOngoing(true)
            .setContentIntent(openApp)
            .addAction(0, "Stop", stop)
            .build()
    }
}
