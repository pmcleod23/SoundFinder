package com.mcleod.soundfinder

import android.content.Context
import android.media.RingtoneManager
import android.net.Uri

/** Small settings store (SharedPreferences, private to the app). */
object Prefs {
    private const val FILE = "settings"
    private const val KEY_URI = "alarm_uri"
    private const val KEY_NAME = "alarm_name"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    const val BUILT_IN_NAME = "I'm over here (built-in)"

    /** The voice clip packaged inside the APK (res/raw/im_over_here.mp3). */
    fun builtInUri(ctx: Context): Uri =
        Uri.parse("android.resource://${ctx.packageName}/${R.raw.im_over_here}")

    /** Last-resort fallback: the phone's own default alarm sound. */
    fun systemDefaultUri(): Uri =
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

    /** The chosen sound; the built-in voice clip until the user picks something else. */
    fun alarmUri(ctx: Context): Uri =
        sp(ctx).getString(KEY_URI, null)?.let(Uri::parse) ?: builtInUri(ctx)

    fun alarmName(ctx: Context): String =
        sp(ctx).getString(KEY_NAME, null) ?: BUILT_IN_NAME

    /** Back to the built-in clip (clears the saved choice). */
    fun useBuiltIn(ctx: Context) {
        sp(ctx).edit().remove(KEY_URI).remove(KEY_NAME).apply()
    }

    private const val KEY_STOP_ON_PICKUP = "stop_on_pickup"

    fun stopOnPickup(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_STOP_ON_PICKUP, true)

    fun setStopOnPickup(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_STOP_ON_PICKUP, on).apply()
    }

    private const val KEY_FLASH = "flash_on_alarm"

    fun flashOnAlarm(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_FLASH, true)

    fun setFlashOnAlarm(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_FLASH, on).apply()
    }

    private const val KEY_SOUND = "play_sound"
    private const val KEY_VIBRATE = "vibrate"
    private const val KEY_SCREEN_FLASH = "flash_screen"

    fun playSound(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_SOUND, true)
    fun setPlaySound(ctx: Context, on: Boolean) { sp(ctx).edit().putBoolean(KEY_SOUND, on).apply() }

    fun vibrate(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_VIBRATE, true)
    fun setVibrate(ctx: Context, on: Boolean) { sp(ctx).edit().putBoolean(KEY_VIBRATE, on).apply() }

    fun flashScreen(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_SCREEN_FLASH, true)
    fun setFlashScreen(ctx: Context, on: Boolean) { sp(ctx).edit().putBoolean(KEY_SCREEN_FLASH, on).apply() }

    private const val KEY_PAUSE_IN_USE = "pause_when_in_use"

    fun pauseWhenInUse(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_PAUSE_IN_USE, true)
    fun setPauseWhenInUse(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_PAUSE_IN_USE, on).apply()
    }

    enum class Trigger { WHISTLE, CLAP, RECORDING }

    private const val KEY_TRIGGER = "trigger"
    private const val KEY_CLAP_SENS = "clap_sensitivity"

    fun trigger(ctx: Context): Trigger =
        runCatching { Trigger.valueOf(sp(ctx).getString(KEY_TRIGGER, null) ?: "") }
            .getOrDefault(Trigger.WHISTLE)
    fun setTrigger(ctx: Context, t: Trigger) { sp(ctx).edit().putString(KEY_TRIGGER, t.name).apply() }

    private const val KEY_SENSITIVITY = "sensitivity"

    /**
     * Mic sensitivity, 0.0 (least) .. 1.0 (most), shared by whistle and clap detection.
     * Carries over a v1.6 clap setting: Low -> 0.0, Normal -> 0.5, High -> 1.0.
     */
    fun sensitivity(ctx: Context): Double {
        val p = sp(ctx)
        if (p.contains(KEY_SENSITIVITY)) return p.getFloat(KEY_SENSITIVITY, 0.5f).toDouble()
        return when (p.getString(KEY_CLAP_SENS, null)) {
            "LOW" -> 0.0
            "HIGH" -> 1.0
            else -> SensitivityMap.DEFAULT
        }
    }

    fun setSensitivity(ctx: Context, s: Double) {
        sp(ctx).edit().putFloat(KEY_SENSITIVITY, s.coerceIn(0.0, 1.0).toFloat()).remove(KEY_CLAP_SENS).apply()
    }

    /** Remembers which runtime permissions we've already prompted for. */
    fun wasAsked(ctx: Context, permission: String): Boolean =
        sp(ctx).getBoolean("asked_$permission", false)

    fun markAsked(ctx: Context, permission: String) {
        sp(ctx).edit().putBoolean("asked_$permission", true).apply()
    }

    fun setAlarm(ctx: Context, uri: Uri, name: String) {
        sp(ctx).edit().putString(KEY_URI, uri.toString()).putString(KEY_NAME, name).apply()
    }
}
