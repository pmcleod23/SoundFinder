package com.mcleod.soundfinder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class WhistleDetectorTest {

    private val rate = 16_000
    private val frame = 1024

    /** Runs a signal (as a function of sample index) through the detector; returns detection count. */
    private fun detections(seconds: Double, signal: (Int) -> Double): Int {
        val d = WhistleDetector()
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

    private fun sine(freq: Double, amp: Double) = { n: Int -> amp * sin(2 * PI * freq * n / rate) }

    @Test fun steadyWhistle_isDetected() {
        assertEquals(1, detections(1.0, sine(2000.0, 0.3)))
    }

    @Test fun quietWhistle_isDetected() {
        // -30 dBFS: a whistle across a room
        assertEquals(1, detections(1.0, sine(1800.0, 0.03)))
    }

    @Test fun slidingWhistle_isDetected() {
        // pitch rising 1500 -> 2500 Hz over 1 s (phase-continuous chirp)
        val f0 = 1500.0; val k = 1000.0
        assertEquals(1, detections(1.0) { n ->
            val t = n.toDouble() / rate
            0.3 * sin(2 * PI * (f0 * t + k * t * t / 2))
        })
    }

    @Test fun whistleWithBackgroundNoise_isDetected() {
        val rnd = Random(7)
        val tone = sine(2200.0, 0.2)
        assertEquals(1, detections(1.0) { n -> tone(n) + (rnd.nextDouble() * 2 - 1) * 0.05 })
    }

    @Test fun shortBlip_isIgnored() {
        // 200 ms beep, then silence
        val tone = sine(2000.0, 0.3)
        assertEquals(0, detections(1.0) { n -> if (n < rate / 5) tone(n) else 0.0 })
    }

    @Test fun silence_isIgnored() {
        assertEquals(0, detections(3.0) { 0.0 })
    }

    @Test fun whiteNoise_isIgnored() {
        val rnd = Random(42)
        assertEquals(0, detections(3.0) { (rnd.nextDouble() * 2 - 1) * 0.3 })
    }

    @Test fun harmonicRichVoice_isIgnored() {
        // 200 Hz fundamental with 20 equal harmonics: stand-in for a sustained vowel / hum
        assertEquals(0, detections(2.0) { n ->
            var s = 0.0
            for (h in 1..20) s += sin(2 * PI * 200.0 * h * n / rate)
            s * 0.03
        })
    }

    @Test fun longTone_firesOncePerCooldown() {
        // 5 s continuous: fires at ~0.5 s, cooldown 3 s, fires again at ~4 s
        val hits = detections(5.0, sine(2000.0, 0.3))
        assertEquals(2, hits)
    }

    @Test fun outOfBandTone_isIgnored() {
        assertEquals(0, detections(1.0, sine(300.0, 0.3)))
        assertTrue(detections(1.0, sine(6000.0, 0.3)) == 0)
    }
}
