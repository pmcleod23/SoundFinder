package com.mcleod.soundfinder

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Detects a sustained whistle in a stream of 16-bit PCM frames.
 *
 * How it works, per frame (~64 ms):
 *  1. Apply a Hann window and FFT -> energy per frequency bin (~15.6 Hz per bin).
 *  2. In the whistle band (default 800-4000 Hz) find the strongest bin.
 *  3. "Tonality" = energy in that peak (+-2 bins) / all energy in the band.
 *     A whistle is close to a pure sine, so nearly all band energy sits in one peak
 *     (tonality near 1.0). Speech, music with harmonics, and noise spread energy across
 *     many bins (tonality well below 0.5).
 *  4. A frame counts as "tonal" if tonality and the peak's loudness pass thresholds.
 *
 * Across frames: a whistle is confirmed when tonal frames continue for minDurationMs
 * with the pitch moving smoothly (no jump bigger than maxJumpHz), allowing one dropped frame.
 * After a detection, the detector ignores input for cooldownMs so one whistle = one alarm.
 *
 * Pure Kotlin, no Android dependencies, so it is unit-tested on the PC.
 */
class WhistleDetector(
    private val sampleRate: Int = 16_000,
    private val frameSize: Int = 1024,
    private val minFreqHz: Double = 800.0,
    private val maxFreqHz: Double = 4000.0,
    private val minLevelDb: Double = -50.0,
    private val minTonality: Double = 0.45,
    private val maxJumpHz: Double = 250.0,
    minDurationMs: Int = 500,
    private val maxGapFrames: Int = 1,
    cooldownMs: Int = 3000,
) {
    data class FrameInfo(
        val tonal: Boolean,
        val pitchHz: Double,
        val tonality: Double,
        val levelDb: Double,
    )

    init {
        require(frameSize > 0 && frameSize and (frameSize - 1) == 0) { "frameSize must be a power of 2" }
    }

    private val window = DoubleArray(frameSize) { 0.5 - 0.5 * cos(2 * PI * it / (frameSize - 1)) }
    private val re = DoubleArray(frameSize)
    private val im = DoubleArray(frameSize)
    private val frameMs = frameSize * 1000.0 / sampleRate
    private val minFrames = ceil(minDurationMs / frameMs).toInt()
    private val cooldownFrames = ceil(cooldownMs / frameMs).toInt()
    private val loBin = ceil(minFreqHz * frameSize / sampleRate).toInt()
    private val hiBin = min((maxFreqHz * frameSize / sampleRate).toInt(), frameSize / 2 - 1)

    private var run = 0
    private var gap = 0
    private var lastPitch = 0.0
    private var cooldown = 0

    /** Analysis of the most recent frame, for the on-screen readout. */
    var lastFrame = FrameInfo(false, 0.0, 0.0, -120.0)
        private set

    /** Feed one frame. Returns true on the frame where a whistle is confirmed. */
    fun process(samples: ShortArray, n: Int = samples.size): Boolean {
        val count = min(n, frameSize)
        for (i in 0 until frameSize) {
            re[i] = if (i < count) samples[i] / 32768.0 * window[i] else 0.0
            im[i] = 0.0
        }
        fft(re, im)

        var total = 0.0
        var peakBin = loBin
        var peakPow = 0.0
        for (k in loBin..hiBin) {
            val p = re[k] * re[k] + im[k] * im[k]
            total += p
            if (p > peakPow) { peakPow = p; peakBin = k }
        }
        var peakBand = 0.0
        for (k in max(loBin, peakBin - 2)..min(hiBin, peakBin + 2)) {
            peakBand += re[k] * re[k] + im[k] * im[k]
        }
        val tonality = if (total > 0) peakBand / total else 0.0
        // Hann-windowed sine of amplitude A peaks at |X| = A * N / 4, so A = 4|X| / N.
        val amplitude = 4 * sqrt(peakPow) / frameSize
        val levelDb = 20 * log10(amplitude.coerceAtLeast(1e-6))
        val pitch = peakBin.toDouble() * sampleRate / frameSize
        val tonal = tonality >= minTonality && levelDb >= minLevelDb
        lastFrame = FrameInfo(tonal, pitch, tonality, levelDb)

        if (cooldown > 0) { cooldown--; return false }

        if (tonal && (run == 0 || abs(pitch - lastPitch) <= maxJumpHz)) {
            run++; gap = 0; lastPitch = pitch
        } else if (run > 0 && gap < maxGapFrames) {
            gap++ // tolerate a single dropped / glitchy frame
        } else {
            run = if (tonal) 1 else 0
            gap = 0
            if (tonal) lastPitch = pitch
        }

        if (run >= minFrames) {
            run = 0; gap = 0; cooldown = cooldownFrames
            return true
        }
        return false
    }

    /** In-place iterative radix-2 Cooley-Tukey FFT. */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wRe = cos(ang)
            val wIm = sin(ang)
            val half = len / 2
            var i = 0
            while (i < n) {
                var cRe = 1.0
                var cIm = 0.0
                for (k in 0 until half) {
                    val a = i + k
                    val b = a + half
                    val vRe = re[b] * cRe - im[b] * cIm
                    val vIm = re[b] * cIm + im[b] * cRe
                    re[b] = re[a] - vRe; im[b] = im[a] - vIm
                    re[a] += vRe; im[a] += vIm
                    val nRe = cRe * wRe - cIm * wIm
                    cIm = cRe * wIm + cIm * wRe
                    cRe = nRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}
