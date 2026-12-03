package com.mcleod.soundfinder

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/**
 * Detects three evenly spaced hand claps.
 *
 * A clap is a sudden, short, bright burst of sound:
 *  - **Sudden:** the level jumps well above the background noise in under ~16 ms.
 *  - **Short:** it falls back by 12 dB within [MAX_CLAP_MS]. Speech, music, a tone or a
 *    running tap stay loud and are rejected.
 *  - **Bright:** much of its energy is high-frequency. A knock on a table or a door slam
 *    is mostly low-frequency and is rejected. Measured cheaply with a first-difference
 *    filter: for a pure tone of frequency f the ratio is (2 sin(pi f / rate))^2, so
 *    ~0.006 at 200 Hz, ~0.34 at 1.5 kHz, ~2 for white noise.
 *
 * Three claps fire the alarm when each gap is [MIN_GAP_MS]..[MAX_GAP_MS] and the two gaps
 * are within 2x of each other (a deliberate rhythm, not random bangs).
 *
 * Audio is processed in 8 ms blocks (128 samples at 16 kHz) for timing precision; the
 * service still hands over ~64 ms frames.
 */
class ClapDetector(
    private val sampleRate: Int = 16_000,
    sensitivity: Sensitivity = Sensitivity.NORMAL,
) {
    enum class Sensitivity(
        /** How far above the background noise a clap must rise. */
        val riseDb: Double,
        /** Absolute loudness a clap must reach (dBFS, 0 = full scale). */
        val minLevelDb: Double,
    ) {
        LOW(riseDb = 20.0, minLevelDb = -25.0),
        NORMAL(riseDb = 15.0, minLevelDb = -35.0),
        HIGH(riseDb = 10.0, minLevelDb = -45.0),
    }

    companion object {
        const val BLOCK = 128
        const val CLAPS_NEEDED = 3
        const val MAX_CLAP_MS = 150.0
        const val MIN_GAP_MS = 150.0
        const val MAX_GAP_MS = 800.0
        const val MAX_GAP_RATIO = 2.0
        const val COOLDOWN_MS = 3_000.0
        const val MIN_BRIGHTNESS = 0.2
        private const val DECAY_DB = 12.0
        private const val SHARP_RISE_DB = 8.0
        private const val QUIET_MARGIN_DB = 6.0
    }

    private val riseDb = sensitivity.riseDb
    private val minLevelDb = sensitivity.minLevelDb
    private val blockMs = BLOCK * 1000.0 / sampleRate

    private enum class State { IDLE, IN_BURST, WAIT_QUIET }

    private var state = State.IDLE
    private var floorDb = -70.0
    private var prevDb = -90.0
    private var prev2Db = -90.0
    private var burstStartMs = 0.0
    private var peakDb = -90.0
    private var peakBrightness = 0.0
    private var nowMs = 0.0
    private var cooldownUntilMs = -1.0
    private val claps = ArrayDeque<Double>()

    private val pending = ShortArray(BLOCK)
    private var pendingCount = 0
    private var lastSample = 0.0

    /** Number of single claps heard in the current sequence (for display/debugging). */
    val clapsInSequence: Int get() = claps.size

    /** Feeds one frame of 16-bit PCM; returns true if a 3-clap pattern completed in it. */
    fun process(samples: ShortArray, n: Int = samples.size): Boolean {
        var fired = false
        for (i in 0 until n) {
            pending[pendingCount++] = samples[i]
            if (pendingCount == BLOCK) {
                if (processBlock()) fired = true
                pendingCount = 0
            }
        }
        return fired
    }

    private fun processBlock(): Boolean {
        var energy = 0.0
        var diffEnergy = 0.0
        var last = lastSample
        for (i in 0 until BLOCK) {
            val s = pending[i] / 32768.0
            energy += s * s
            val d = s - last
            diffEnergy += d * d
            last = s
        }
        lastSample = last
        energy /= BLOCK
        diffEnergy /= BLOCK
        val db = 10 * log10(max(energy, 1e-9))
        val brightness = if (energy > 1e-9) diffEnergy / energy else 0.0

        nowMs += blockMs
        var fired = false

        when (state) {
            State.IDLE -> {
                val sharpRise = db - min(prevDb, prev2Db) >= SHARP_RISE_DB
                if (sharpRise && db >= floorDb + riseDb && db >= minLevelDb) {
                    state = State.IN_BURST
                    burstStartMs = nowMs
                    peakDb = db
                    peakBrightness = brightness
                } else {
                    // Track background noise: drop quickly, rise slowly (a few seconds).
                    floorDb += (db - floorDb) * (if (db < floorDb) 0.2 else 0.002)
                    floorDb = floorDb.coerceIn(-90.0, 0.0)
                }
            }
            State.IN_BURST -> {
                if (db > peakDb) {
                    peakDb = db
                    peakBrightness = brightness
                }
                val duration = nowMs - burstStartMs
                if (db <= peakDb - DECAY_DB) {
                    state = State.IDLE
                    if (duration <= MAX_CLAP_MS && peakBrightness >= MIN_BRIGHTNESS) {
                        fired = onClap(burstStartMs)
                    }
                } else if (duration > MAX_CLAP_MS) {
                    state = State.WAIT_QUIET // a sustained sound, not a clap
                }
            }
            State.WAIT_QUIET -> {
                if (db < floorDb + QUIET_MARGIN_DB) state = State.IDLE
            }
        }

        prev2Db = prevDb
        prevDb = db
        return fired
    }

    private fun onClap(t: Double): Boolean {
        if (t < cooldownUntilMs) return false
        val last = claps.lastOrNull()
        if (last != null) {
            val gap = t - last
            if (gap < MIN_GAP_MS) return false // echo or a double-hit, not a new clap
            if (gap > MAX_GAP_MS) claps.clear()
        }
        claps.addLast(t)
        while (claps.size > CLAPS_NEEDED) claps.removeFirst()
        if (claps.size < CLAPS_NEEDED) return false

        val g1 = claps[1] - claps[0]
        val g2 = claps[2] - claps[1]
        val even = max(g1, g2) / min(g1, g2) <= MAX_GAP_RATIO
        if (even) {
            claps.clear()
            cooldownUntilMs = t + COOLDOWN_MS
            return true
        }
        claps.removeFirst() // keep the last two; the next clap may complete a good rhythm
        return false
    }
}
