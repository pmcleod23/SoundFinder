package com.mcleod.soundfinder

import com.mcleod.soundfinder.ClapDetector.Sensitivity
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class ClapDetectorTest {

    private val rate = 16_000
    private val frame = 1024

    private fun detections(
        seconds: Double,
        sensitivity: Sensitivity = Sensitivity.NORMAL,
        signal: (Int) -> Double,
    ): Int {
        val d = ClapDetector(rate, sensitivity)
        val total = (seconds * rate).toInt()
        val buf = ShortArray(frame)
        var hits = 0
        var i = 0
        while (i + frame <= total) {
            for (k in 0 until frame) {
                buf[k] = (signal(i + k).coerceIn(-1.0, 1.0) * 32767).toInt().toShort()
            }
            if (d.process(buf, frame)) hits++
            i += frame
        }
        return hits
    }

    /**
     * Synthetic clap: a burst of white noise with a ~15 ms exponential decay, starting at
     * each time in [startsMs]. Real claps are noisy and bright, so this is a fair stand-in.
     */
    private fun claps(startsMs: List<Int>, amp: Double = 0.5, seed: Int = 1): (Int) -> Double {
        val rnd = Random(seed)
        val noise = DoubleArray(rate * 10) { rnd.nextDouble() * 2 - 1 }
        val starts = startsMs.map { it * rate / 1000 }
        return { n ->
            var s = 0.0
            for (st in starts) {
                val k = n - st
                if (k in 0 until rate / 5) s += amp * noise[n % noise.size] * exp(-k / (0.015 * rate))
            }
            s
        }
    }

    private fun evenClaps(count: Int, gapMs: Int, firstMs: Int = 300) =
        List(count) { firstMs + it * gapMs }

    @Test fun threeEvenClaps_areDetected() {
        assertEquals(1, detections(2.0, signal = claps(evenClaps(3, 350))))
    }

    @Test fun threeFastClaps_areDetected() {
        assertEquals(1, detections(2.0, signal = claps(evenClaps(3, 200))))
    }

    @Test fun threeSlowishClaps_areDetected() {
        assertEquals(1, detections(3.0, signal = claps(evenClaps(3, 700))))
    }

    @Test fun twoClaps_areIgnored() {
        assertEquals(0, detections(2.0, signal = claps(evenClaps(2, 350))))
    }

    @Test fun clapsTooFarApart_areIgnored() {
        assertEquals(0, detections(4.0, signal = claps(evenClaps(3, 1000))))
    }

    @Test fun unevenRhythm_isIgnored() {
        // gaps of 200 ms and 700 ms: 3.5x apart
        assertEquals(0, detections(2.0, signal = claps(listOf(300, 500, 1200))))
    }

    @Test fun unevenThenEven_isDetected() {
        // 300, 1000 (700 gap), 1200 (200 gap) -> uneven; next clap at 1400 makes 200/200
        assertEquals(1, detections(2.5, signal = claps(listOf(300, 1000, 1200, 1400))))
    }

    @Test fun clapsOverBackgroundNoise_areDetected() {
        val rnd = Random(9)
        val c = claps(evenClaps(3, 400))
        assertEquals(1, detections(2.5) { n -> c(n) + (rnd.nextDouble() * 2 - 1) * 0.02 })
    }

    @Test fun sixClaps_fireOnlyOnce() {
        // second set of three falls inside the 3 s cooldown
        assertEquals(1, detections(3.5, signal = claps(evenClaps(6, 350))))
    }

    @Test fun quietClaps_dependOnSensitivity() {
        // peak around -40 dBFS: a soft clap across a room
        val quiet = claps(evenClaps(3, 350), amp = 0.02)
        assertEquals(0, detections(2.0, Sensitivity.LOW, quiet))
        assertEquals(0, detections(2.0, Sensitivity.NORMAL, quiet))
        assertEquals(1, detections(2.0, Sensitivity.HIGH, quiet))
    }

    @Test fun silence_isIgnored() {
        assertEquals(0, detections(3.0) { 0.0 })
    }

    @Test fun steadyNoise_isIgnored() {
        val rnd = Random(42)
        assertEquals(0, detections(3.0) { (rnd.nextDouble() * 2 - 1) * 0.3 })
    }

    @Test fun whistle_isIgnored() {
        assertEquals(0, detections(3.0) { n -> 0.3 * sin(2 * PI * 2000.0 * n / rate) })
    }

    @Test fun lowThudKnocks_areIgnored() {
        // Three evenly spaced 150 Hz thumps (table knock / door): sudden and short but not bright
        val starts = evenClaps(3, 350).map { it * rate / 1000 }
        assertEquals(0, detections(2.0) { n ->
            var s = 0.0
            for (st in starts) {
                val k = n - st
                if (k in 0 until rate / 5) s += 0.6 * sin(2 * PI * 150.0 * k / rate) * exp(-k / (0.02 * rate))
            }
            s
        })
    }

    @Test fun sustainedBursts_areIgnored() {
        // three 400 ms noise blasts (e.g. a tap running, a blender): too long to be claps
        val rnd = Random(3)
        assertEquals(0, detections(3.0) { n ->
            val t = n * 1000 / rate
            val on = (t in 300..700) || (t in 1100..1500) || (t in 1900..2300)
            if (on) (rnd.nextDouble() * 2 - 1) * 0.4 else 0.0
        })
    }
}
