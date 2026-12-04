package com.mcleod.soundfinder

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * "My Recording" trigger: the user records a word or whistled tune 3 times; SoundFinder then
 * listens for something that sounds like it.
 *
 * Classic speaker-dependent template matching (no machine-learning libraries):
 *  1. FeatureExtractor turns audio into MFCCs: every 16 ms, 12 numbers describing the shape of
 *     the spectrum on the mel (hearing) scale. Loudness (c0) is dropped, so distance from the
 *     phone matters less.
 *  2. SoundStream tracks the background-noise level and cuts out each separate sound: it starts
 *     when the level rises riseDb above the background and ends after ~240 ms of quiet.
 *  3. RecordingMatcher compares a sound with each recorded take using dynamic time warping
 *     (DTW), which lines the two up even if one is said faster or slower.
 *  4. The match threshold comes from how different the user's own 3 takes were from each other,
 *     scaled by the sensitivity slider.
 *
 * Only these numbers are stored, never the audio. Pure Kotlin, unit-tested on the PC.
 */

/** Turns 32 ms frames of audio into a level (dBFS) and 12 MFCCs. */
class FeatureExtractor(private val sampleRate: Int = 16_000) {
    companion object {
        const val FRAME = 512 // 32 ms at 16 kHz
        const val HOP = 256   // 16 ms
        const val FILTERS = 26
        const val COEFFS = 12
        private const val LOW_HZ = 100.0
        private const val HIGH_HZ = 7600.0
    }

    private val window = DoubleArray(FRAME) { 0.5 - 0.5 * cos(2 * PI * it / (FRAME - 1)) }
    private val re = DoubleArray(FRAME)
    private val im = DoubleArray(FRAME)
    private val energies = DoubleArray(FILTERS)
    private val bins = FRAME / 2 + 1

    /** Triangular mel filters, as weights per FFT bin. */
    private val filters: Array<DoubleArray> = run {
        fun mel(hz: Double) = 2595.0 * log10(1 + hz / 700.0)
        fun hz(mel: Double) = 700.0 * (10.0.pow(mel / 2595.0) - 1)
        val lo = mel(LOW_HZ)
        val hi = mel(HIGH_HZ)
        val edges = DoubleArray(FILTERS + 2) { hz(lo + (hi - lo) * it / (FILTERS + 1)) }
        Array(FILTERS) { m ->
            val l = edges[m]; val c = edges[m + 1]; val r = edges[m + 2]
            DoubleArray(bins) { k ->
                val f = k.toDouble() * sampleRate / FRAME
                when {
                    f <= l || f >= r -> 0.0
                    f <= c -> (f - l) / (c - l)
                    else -> (r - f) / (r - c)
                }
            }
        }
    }

    /** DCT-II rows for coefficients 1..COEFFS (c0 = overall loudness, left out). */
    private val dct = Array(COEFFS) { n ->
        DoubleArray(FILTERS) { m -> cos(PI * (n + 1) * (m + 0.5) / FILTERS) }
    }

    /** Analyses [frame] (FRAME samples, -1..1). Writes MFCCs into [out]; returns the level in dBFS. */
    fun analyse(frame: DoubleArray, out: DoubleArray): Double {
        var sum = 0.0
        for (i in 0 until FRAME) sum += frame[i] * frame[i]
        val levelDb = 20 * log10(sqrt(sum / FRAME).coerceAtLeast(1e-6))

        // Pre-emphasis lifts the highs (consonants, whistle overtones), then window + FFT.
        for (i in 0 until FRAME) {
            val prev = if (i > 0) frame[i - 1] else 0.0
            re[i] = (frame[i] - 0.97 * prev) * window[i]
            im[i] = 0.0
        }
        Fft.transform(re, im)

        for (m in 0 until FILTERS) {
            var e = 0.0
            val w = filters[m]
            for (k in 0 until bins) if (w[k] > 0) e += w[k] * (re[k] * re[k] + im[k] * im[k])
            energies[m] = ln(e + 1e-10)
        }
        for (n in 0 until COEFFS) {
            var c = 0.0
            val row = dct[n]
            for (m in 0 until FILTERS) c += row[m] * energies[m]
            out[n] = c
        }
        return levelDb
    }
}

/**
 * Splits a continuous stream of audio into separate sounds and hands each one (as MFCC frames)
 * to a callback.
 *
 * A sound starts when the level is at least [riseDb] above the background and at least
 * [minLevelDb], for 2 frames in a row (32 ms). It ends after END_QUIET frames (~240 ms) below
 * that (with 6 dB of slack). Sounds shorter than ~0.2 s are ignored; anything still going after
 * ~3 s is treated as new background noise (music, a running tap) and dropped.
 */
class SoundStream(
    private val minLevelDb: Double,
    private val riseDb: Double = 10.0,
    sampleRate: Int = 16_000,
) {
    companion object {
        const val MIN_FRAMES = 12  // ~0.19 s
        const val MAX_FRAMES = 190 // ~3 s
        private const val END_QUIET = 15
        private const val PRE_ROLL = 3
        private const val START_FRAMES = 2
        /** Below this is digital silence (mic still starting up), not real room noise. */
        private const val DIGITAL_SILENCE_DB = -100.0
        /** Frames (~300 ms) spent learning the room's noise level while the mic settles. */
        private const val WARMUP_FRAMES = 19
    }

    private var warmup = WARMUP_FRAMES

    private val fx = FeatureExtractor(sampleRate)
    private val buf = DoubleArray(FeatureExtractor.FRAME * 8)
    private var bufLen = 0
    private val frame = DoubleArray(FeatureExtractor.FRAME)

    private var floor: Double? = null
    private val recent = ArrayDeque<DoubleArray>()
    private var loudRun = 0
    private var segment: MutableList<DoubleArray>? = null
    private var lastActive = 0
    private var quiet = 0

    /** Level of the most recent 16 ms frame, dBFS (for a live meter). */
    var lastLevelDb = -120.0
        private set

    fun feed(samples: ShortArray, n: Int = samples.size, onSound: (Array<DoubleArray>) -> Unit) {
        var i = 0
        while (i < n) {
            val take = min(n - i, buf.size - bufLen)
            for (k in 0 until take) buf[bufLen + k] = samples[i + k] / 32768.0
            bufLen += take
            i += take
            while (bufLen >= FeatureExtractor.FRAME) {
                System.arraycopy(buf, 0, frame, 0, FeatureExtractor.FRAME)
                step(frame, onSound)
                System.arraycopy(buf, FeatureExtractor.HOP, buf, 0, bufLen - FeatureExtractor.HOP)
                bufLen -= FeatureExtractor.HOP
            }
        }
    }

    /** Ends a sound that is still in progress (end of a recording). */
    fun flush(onSound: (Array<DoubleArray>) -> Unit) {
        segment?.let { finish(it, onSound) }
        segment = null
    }

    private fun step(frame: DoubleArray, onSound: (Array<DoubleArray>) -> Unit) {
        val feat = DoubleArray(FeatureExtractor.COEFFS)
        val level = fx.analyse(frame, feat)
        lastLevelDb = level

        val seg = segment
        if (seg == null && level < DIGITAL_SILENCE_DB) {
            loudRun = 0 // exact zeros say nothing about the room; don't learn from them
            return
        }
        val bg = floor ?: level.also { floor = it }
        if (warmup > 0) {
            warmup--
            floor = bg + (level - bg) * 0.3
            return
        }

        if (seg == null) {
            recent.addLast(feat)
            if (recent.size > PRE_ROLL) recent.removeFirst()
            val loud = level >= max(bg + riseDb, minLevelDb)
            loudRun = if (loud) loudRun + 1 else 0
            if (loudRun >= START_FRAMES) {
                segment = recent.toMutableList()
                lastActive = segment!!.size
                quiet = 0
                loudRun = 0
            } else {
                // Background: follows quieter levels quickly, louder ones slowly (~0.8 s).
                floor = bg + (level - bg) * (if (level < bg) 0.5 else 0.02)
            }
            return
        }

        seg.add(feat)
        val active = level >= max(bg + riseDb - 6, minLevelDb - 6)
        if (active) { quiet = 0; lastActive = seg.size } else quiet++

        if (quiet >= END_QUIET) {
            finish(seg, onSound)
            segment = null
        } else if (seg.size > MAX_FRAMES) {
            // Too long to be a word or whistle: it's the new background.
            segment = null
            floor = level
            recent.clear()
        }
    }

    private fun finish(seg: List<DoubleArray>, onSound: (Array<DoubleArray>) -> Unit) {
        val end = min(seg.size, lastActive + 2)
        recent.clear()
        if (end >= MIN_FRAMES && end <= MAX_FRAMES) onSound(seg.subList(0, end).toTypedArray())
    }
}

object RecordingMatcher {
    /** Smallest "spread" between takes allowed, so near-identical takes don't make it impossible to match. */
    private const val MIN_BASE = 2.0

    /** The user's recording, ready to match against: normalised takes and how much they varied. */
    class Model(val templates: List<Array<DoubleArray>>, val base: Double) {
        val meanFrames: Double = templates.map { it.size }.average()
        val seconds: Double get() = meanFrames * FeatureExtractor.HOP / 16_000.0
    }

    sealed interface Enrolment {
        data class Ok(val model: Model) : Enrolment
        /** Take [index] (0-based) sounded unlike the other two; record it again. */
        data class Retake(val index: Int) : Enrolment
    }

    /**
     * Match limit in "spreads" (how far apart the user's own takes were): sensitivity 0.0 ->
     * 1.0, 0.5 -> 1.4, 1.0 -> 1.8. The first on-phone test (v1.7 build 1) false-triggered at
     * 1.8 spreads, so 1.5-2.5 was too loose for real speech. The main screen lists recent
     * scores in spreads for further tuning.
     */
    fun limitSpreads(sensitivity: Double) = 1.0 + 0.8 * sensitivity.coerceIn(0.0, 1.0)

    /** Distance at or below which a sound counts as a match. */
    fun threshold(model: Model, sensitivity: Double) = model.base * limitSpreads(sensitivity)

    /** A sound must last 0.6x-1.6x as long as the recording to be compared at all. */
    private const val MIN_LENGTH_RATIO = 0.6
    private const val MAX_LENGTH_RATIO = 1.6

    /** Ignore the first 300 ms of a take: phone mics settle (ramp up) when recording starts. */
    private const val SETTLE_FRAMES = 19

    /**
     * Cuts the sound out of a whole recorded take. Returns its MFCC frames, or null if nothing
     * stood out from the background.
     *
     * Works on the complete take rather than as it streams in, so it can't be fooled by how the
     * mic starts up:
     *  - background = the 20th-percentile frame level (the quieter part of the take),
     *  - the sound must peak at least 10 dB above that,
     *  - frames count as part of it when within 30 dB of the peak and 6 dB above background,
     *  - the sound is the run of such frames around the loudest moment, bridging pauses up to
     *    ~240 ms (gaps inside a word or between two words).
     */
    fun extract(pcm: ShortArray): Array<DoubleArray>? {
        val fx = FeatureExtractor()
        val frame = DoubleArray(FeatureExtractor.FRAME)
        val levels = ArrayList<Double>()
        val feats = ArrayList<DoubleArray>()
        var i = 0
        while (i + FeatureExtractor.FRAME <= pcm.size) {
            for (k in 0 until FeatureExtractor.FRAME) frame[k] = pcm[i + k] / 32768.0
            val f = DoubleArray(FeatureExtractor.COEFFS)
            levels += fx.analyse(frame, f)
            feats += f
            i += FeatureExtractor.HOP
        }
        // Skip the settling time and any digital silence (exact zeros) for the background.
        val start = min(SETTLE_FRAMES, levels.size)
        val real = (start until levels.size).filter { levels[it] > -100.0 }
        if (real.size < SoundStream.MIN_FRAMES) return null
        val sorted = real.map { levels[it] }.sorted()
        val background = sorted[(sorted.size * 0.2).toInt()]
        val peakAt = real.maxBy { levels[it] }
        val peak = levels[peakAt]
        if (peak < background + 10) return null

        val gate = max(background + 6, peak - 30)
        fun loud(j: Int) = j >= start && levels[j] > -100.0 && levels[j] >= gate
        var first = peakAt
        var last = peakAt
        var j = peakAt - 1
        var gap = 0
        while (j >= start && gap <= 15) { if (loud(j)) { first = j; gap = 0 } else gap++; j-- }
        j = peakAt + 1; gap = 0
        while (j < levels.size && gap <= 15) { if (loud(j)) { last = j; gap = 0 } else gap++; j++ }

        val from = max(start, first - 2)
        val to = min(levels.size - 1, last + 2)
        val len = to - from + 1
        if (len < SoundStream.MIN_FRAMES || len > SoundStream.MAX_FRAMES) return null
        return feats.subList(from, to + 1).toTypedArray()
    }

    /** Builds the model from 3 (or more) takes, or says which take to redo. */
    fun enrol(takes: List<Array<DoubleArray>>): Enrolment {
        require(takes.size >= 2) { "Need at least 2 takes" }
        val t = takes.map(::normalise)
        val d = Array(t.size) { DoubleArray(t.size) }
        val pairs = mutableListOf<Double>()
        for (i in t.indices) for (j in i + 1 until t.size) {
            d[i][j] = dtw(t[i], t[j]); d[j][i] = d[i][j]
            pairs += d[i][j]
        }
        if (t.size >= 3) {
            // One take far from both others (e.g. a cough, or a different word) -> redo it.
            val avg = t.indices.map { i -> t.indices.filter { it != i }.map { d[i][it] }.average() }
            val worst = avg.indices.maxBy { avg[it] }
            val others = t.indices.filter { it != worst }
            val othersPair = d[others[0]][others[1]]
            if (avg[worst] > 2.0 * max(othersPair, MIN_BASE) || avg[worst].isInfinite()) {
                return Enrolment.Retake(worst)
            }
        }
        return Enrolment.Ok(Model(t, max(pairs.filter { it.isFinite() }.average(), MIN_BASE)))
    }

    /** How far [sound] is from the recording: mean of the two closest takes. Infinity = wrong length. */
    fun score(model: Model, sound: Array<DoubleArray>): Double {
        val lengthRatio = sound.size / model.meanFrames
        if (lengthRatio < MIN_LENGTH_RATIO || lengthRatio > MAX_LENGTH_RATIO) return Double.POSITIVE_INFINITY
        val s = normalise(sound)
        val d = model.templates.map { dtw(it, s) }.sorted()
        return if (d.size >= 2) (d[0] + d[1]) / 2 else d[0]
    }

    /** Subtracts each coefficient's average (cepstral mean normalisation): cancels mic/room colour. */
    fun normalise(frames: Array<DoubleArray>): Array<DoubleArray> {
        val dims = frames[0].size
        val mean = DoubleArray(dims)
        for (f in frames) for (k in 0 until dims) mean[k] += f[k]
        for (k in 0 until dims) mean[k] /= frames.size
        return Array(frames.size) { i -> DoubleArray(dims) { k -> frames[i][k] - mean[k] } }
    }

    /**
     * Dynamic time warping: the cheapest way to line up [a] and [b] frame by frame, allowing
     * either to be stretched. Cost per step = Euclidean distance between frames; the total is
     * divided by (n + m) so long and short sounds are comparable. Sounds whose lengths differ by
     * more than 2x are not compared (Infinity).
     */
    fun dtw(a: Array<DoubleArray>, b: Array<DoubleArray>): Double {
        val n = a.size
        val m = b.size
        if (n == 0 || m == 0 || n > 2 * m || m > 2 * n) return Double.POSITIVE_INFINITY
        var prev = DoubleArray(m + 1) { Double.POSITIVE_INFINITY }
        var cur = DoubleArray(m + 1)
        prev[0] = 0.0
        for (i in 1..n) {
            cur[0] = Double.POSITIVE_INFINITY
            for (j in 1..m) {
                var s = 0.0
                val x = a[i - 1]; val y = b[j - 1]
                for (k in x.indices) { val diff = x[k] - y[k]; s += diff * diff }
                cur[j] = sqrt(s) + min(prev[j - 1], min(prev[j], cur[j - 1]))
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[m] / (n + m)
    }

    // --- Storage format (numbers only, no audio) -------------------------------------------

    private const val MAGIC = 0x53465231 // "SFR1"

    fun encode(model: Model): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(MAGIC)
            out.writeDouble(model.base)
            out.writeInt(model.templates.size)
            for (t in model.templates) {
                out.writeInt(t.size)
                out.writeInt(t[0].size)
                for (f in t) for (v in f) out.writeFloat(v.toFloat())
            }
        }
        return bytes.toByteArray()
    }

    fun decode(data: ByteArray): Model {
        DataInputStream(ByteArrayInputStream(data)).use { inp ->
            if (inp.readInt() != MAGIC) throw IOException("Not a SoundFinder recording")
            val base = inp.readDouble()
            val count = inp.readInt()
            require(count in 1..10) { "Bad take count" }
            val templates = List(count) {
                val frames = inp.readInt()
                val dims = inp.readInt()
                require(frames in 1..1000 && dims in 1..64) { "Bad take size" }
                Array(frames) { DoubleArray(dims) { inp.readFloat().toDouble() } }
            }
            return Model(templates, base)
        }
    }
}

/** Listens for the user's recording in a live stream of 16-bit PCM. */
class RecordingDetector(
    private val model: RecordingMatcher.Model,
    sensitivity: Double,
    sampleRate: Int = 16_000,
    cooldownMs: Int = 3000,
) {
    private val stream = SoundStream(SensitivityMap.recordingMinLevelDb(sensitivity), sampleRate = sampleRate)
    private val threshold = RecordingMatcher.threshold(model, sensitivity)
    private val cooldownSamples = cooldownMs.toLong() * sampleRate / 1000
    private var cooldown = 0L

    /**
     * Last sound's distance as a share of the threshold: 1.0 or less = match. Infinity = wrong
     * length. Null = nothing heard yet. Shown in Settings to help tuning.
     */
    var lastRatio: Double? = null
        private set

    /** Last sound's distance in "spreads" (independent of sensitivity). Infinity = wrong length. */
    var lastSpreads: Double? = null
        private set

    /** Number of sounds compared so far (tells callers when [lastRatio] is new). */
    var soundsHeard = 0
        private set

    /** Feed one block of audio. Returns true when the recording is heard. */
    fun process(samples: ShortArray, n: Int = samples.size): Boolean {
        var hit = false
        stream.feed(samples, n) { sound ->
            if (cooldown > 0 || hit) return@feed
            val score = RecordingMatcher.score(model, sound)
            val ratio = score / threshold
            lastRatio = ratio
            lastSpreads = score / model.base
            soundsHeard++
            if (ratio <= 1.0) {
                hit = true
                cooldown = cooldownSamples
            }
        }
        if (cooldown > 0) cooldown -= n
        return hit
    }
}

/** In-place radix-2 FFT (size must be a power of 2). */
internal object Fft {
    fun transform(re: DoubleArray, im: DoubleArray) {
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
