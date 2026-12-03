package com.mcleod.soundfinder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Plays the chosen sound as an ALARM so it is audible on silent and through Do Not Disturb
 * (alarms are allowed through DND by default), at full alarm volume, with vibration.
 * Stops on "I found it" (notification or app), when the phone is picked up (if enabled),
 * or after AUTO_STOP_MS.
 *
 * Everything runs on the main thread; start()/stop() are safe to call from any thread.
 */
object Alarm {
    private const val TAG = "Alarm"
    private const val CHANNEL_ID = "alarm"
    private const val NOTIFICATION_ID = 2
    private const val AUTO_STOP_MS = 30_000L

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var savedVolume: Int? = null
    private var appContext: Context? = null

    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    private val autoStop = Runnable { appContext?.let { stopOnMain(it) } }

    /** Clips shorter than this get a gap between repeats instead of seamless looping. */
    private const val SHORT_CLIP_MS = 3_000
    private const val CLIP_GAP_MS = 700L

    private val replay = Runnable {
        player?.let {
            try { it.seekTo(0); it.start() } catch (_: IllegalStateException) { }
        }
    }

    private var pickupListener: SensorEventListener? = null
    private var flashlight: Flashlight? = null

    /** Watches the accelerometer while the alarm sounds; stops it when the phone is picked up. */
    private fun startPickupWatch(ctx: Context) {
        val sm = ctx.getSystemService(SensorManager::class.java)
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val detector = PickupDetector()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val v = e.values
                if (detector.onSample(e.timestamp, v[0].toDouble(), v[1].toDouble(), v[2].toDouble())) {
                    Log.i(TAG, "Pickup detected; stopping alarm")
                    stopOnMain(ctx)
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        // ~50 Hz; events delivered on the main thread (same thread as start/stop).
        sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_GAME, main)
        pickupListener = listener
    }

    private fun stopPickupWatch(ctx: Context) {
        pickupListener?.let { ctx.getSystemService(SensorManager::class.java).unregisterListener(it) }
        pickupListener = null
    }

    fun start(context: Context) {
        val ctx = context.applicationContext
        main.post { startOnMain(ctx) }
    }

    fun stop(context: Context) {
        val ctx = context.applicationContext
        main.post { stopOnMain(ctx) }
    }

    private fun startOnMain(ctx: Context) {
        if (_playing.value) return
        appContext = ctx

        if (Prefs.playSound(ctx)) {
            // Raise the alarm stream to max; the original level is restored on stop.
            val audio = ctx.getSystemService(AudioManager::class.java)
            try {
                savedVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
                audio.setStreamVolume(
                    AudioManager.STREAM_ALARM,
                    audio.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                    0
                )
            } catch (e: SecurityException) {
                Log.w(TAG, "Could not raise alarm volume", e)
                savedVolume = null
            }

            // Chosen sound -> built-in voice clip -> phone's default alarm, first one that plays.
            player = tryPlay(ctx, Prefs.alarmUri(ctx))
                ?: tryPlay(ctx, Prefs.builtInUri(ctx))
                ?: tryPlay(ctx, Prefs.systemDefaultUri())
            if (player == null) Log.e(TAG, "No playable alarm sound")
        }

        if (Prefs.vibrate(ctx)) {
            ctx.getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(
                VibrationEffect.createWaveform(longArrayOf(0, 800, 400), 0), // repeat from index 0
                VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM)
            )
        }

        _playing.value = true // before the alarm screen opens, so it doesn't close itself at once
        showNotification(ctx)
        if (Prefs.flashScreen(ctx)) openAlarmScreen(ctx)
        if (Prefs.stopOnPickup(ctx)) startPickupWatch(ctx)
        if (Prefs.flashOnAlarm(ctx)) {
            flashlight = Flashlight(ctx, main).also { it.start() }
        }
        main.postDelayed(autoStop, AUTO_STOP_MS)
    }

    private fun tryPlay(ctx: Context, uri: Uri): MediaPlayer? {
        val mp = MediaPlayer()
        return try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(ctx, uri)
            mp.prepare()
            if (mp.duration in 1 until SHORT_CLIP_MS) {
                // Short clip (e.g. the 1 s voice line): repeat with a pause so it reads as
                // "I'm over here ... I'm over here" rather than one run-on sound.
                mp.isLooping = false
                mp.setOnCompletionListener { main.postDelayed(replay, CLIP_GAP_MS) }
            } else {
                mp.isLooping = true // ringtones / music are made to loop seamlessly
            }
            mp.start()
            mp
        } catch (e: Exception) {
            Log.w(TAG, "Can't play $uri", e)
            mp.release()
            null
        }
    }

    private fun stopOnMain(ctx: Context) {
        main.removeCallbacks(autoStop)
        main.removeCallbacks(replay)
        stopPickupWatch(ctx)
        flashlight?.stop()
        flashlight = null
        player?.let {
            try { it.stop() } catch (_: IllegalStateException) { }
            it.release()
        }
        player = null

        savedVolume?.let { v ->
            try {
                ctx.getSystemService(AudioManager::class.java)
                    .setStreamVolume(AudioManager.STREAM_ALARM, v, 0)
            } catch (e: SecurityException) {
                Log.w(TAG, "Could not restore alarm volume", e)
            }
        }
        savedVolume = null

        ctx.getSystemService(VibratorManager::class.java).defaultVibrator.cancel()
        ctx.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        _playing.value = false
    }

    private fun alarmScreenIntent(ctx: Context): PendingIntent =
        PendingIntent.getActivity(
            ctx, 3,
            Intent(ctx, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE
        )

    /**
     * Direct launch for when SoundFinder is on screen (e.g. Test alarm). From the background
     * Android blocks this, and the notification's full-screen intent covers that case instead.
     */
    private fun openAlarmScreen(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(ctx, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            Log.i(TAG, "Alarm screen not opened directly; relying on full-screen intent", e)
        }
    }

    private fun showNotification(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Alarm", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Shown while SoundFinder's alarm is sounding"
                setSound(null, null) // the app plays its own sound
                enableVibration(false)
            }
        )
        val found = PendingIntent.getBroadcast(
            ctx, 0,
            Intent(ctx, StopAlarmReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(
            ctx, 2,
            Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Here I am!")
            .setContentText("Whistle detected - tap \"I found it\" to stop")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "I found it", found)
        if (Prefs.flashScreen(ctx)) {
            // With the screen off or locked, Android opens this activity straight away.
            // With the phone unlocked and in use it shows a heads-up banner instead.
            builder.setFullScreenIntent(alarmScreenIntent(ctx), true)
        }
        val n = builder.build()
        try {
            nm.notify(NOTIFICATION_ID, n)
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission not granted", e) // sound still plays
        }
    }
}

/** Receives the notification's "I found it" button. */
class StopAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Alarm.stop(context)
    }
}
