package com.mcleod.soundfinder

/**
 * One sensitivity value (0.0 = least sensitive, 1.0 = most) mapped onto each detector's
 * thresholds. 0.5 reproduces the original tuned defaults; the clap ends of the range match
 * the old Low (0.0) / Normal (0.5) / High (1.0) buttons exactly.
 *
 * Levels are dBFS: 0 is the loudest the mic can record, -60 is very quiet.
 */
object SensitivityMap {
    const val DEFAULT = 0.5

    /** Whistle peak must be at least this loud: -40 (0.0) .. -50 (0.5) .. -60 dBFS (1.0). */
    fun whistleMinLevelDb(s: Double) = -40.0 - 20.0 * s.coerceIn(0.0, 1.0)

    /** Share of band energy in the whistle's peak: 0.55 (0.0) .. 0.45 (0.5) .. 0.35 (1.0). */
    fun whistleMinTonality(s: Double) = 0.55 - 0.2 * s.coerceIn(0.0, 1.0)

    /** How far above background noise a clap must rise: 20 (0.0) .. 15 (0.5) .. 10 dB (1.0). */
    fun clapRiseDb(s: Double) = 20.0 - 10.0 * s.coerceIn(0.0, 1.0)

    /** Clap peak must be at least this loud: -25 (0.0) .. -35 (0.5) .. -45 dBFS (1.0). */
    fun clapMinLevelDb(s: Double) = -25.0 - 20.0 * s.coerceIn(0.0, 1.0)

    /**
     * "My Recording": a sound must reach -45 (0.0) .. -55 (0.5) .. -65 dBFS (1.0) to be compared
     * (and also stand 10 dB above the background). Speech through the voice-recognition input
     * is quieter than whistles or claps, hence lower than the other modes.
     */
    fun recordingMinLevelDb(s: Double) = -45.0 - 20.0 * s.coerceIn(0.0, 1.0)

    /** The loudness line a sound must cross in the current mode, for the on-screen marker. */
    fun minLevelDb(trigger: Prefs.Trigger, s: Double) = when (trigger) {
        Prefs.Trigger.WHISTLE -> whistleMinLevelDb(s)
        Prefs.Trigger.CLAP -> clapMinLevelDb(s)
        Prefs.Trigger.RECORDING -> recordingMinLevelDb(s)
    }

    fun whistleDetector(s: Double, sampleRate: Int, frameSize: Int) = WhistleDetector(
        sampleRate = sampleRate,
        frameSize = frameSize,
        minLevelDb = whistleMinLevelDb(s),
        minTonality = whistleMinTonality(s),
    )
}
