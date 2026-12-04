package com.mcleod.soundfinder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class RecordingMatcherTest {
    private val rate = 16_000

    /** Quiet room noise, then a sound, then quiet again. */
    private fun clip(
        seed: Int, sound: (Int) -> Double, seconds: Double, amp: Double = 0.3, noiseAmp: Double = 0.002,
    ): ShortArray {
        val rnd = Random(seed)
        val pad = rate / 2
        val len = (seconds * rate).toInt()
        return ShortArray(pad + len + pad) { i ->
            val noise = (rnd.nextDouble() * 2 - 1) * noiseAmp
            val s = if (i in pad until pad + len) {
                val k = i - pad
                // Short fade in/out so the edges aren't clicks.
                val env = minOf(1.0, k / 160.0, (len - k) / 160.0)
                sound(k) * amp * env
            } else 0.0
            ((s + noise).coerceIn(-1.0, 1.0) * 32767).toInt().toShort()
        }
    }

    /** Sine sweep from f0 to f1 Hz over n samples, with a 2nd harmonic like a voiced sound. */
    private fun sweep(f0: Double, f1: Double, n: Int): (Int) -> Double {
        return { k ->
            val t = k.toDouble() / rate
            val dur = n.toDouble() / rate
            val phase = 2 * PI * (f0 * t + (f1 - f0) * t * t / (2 * dur))
            0.8 * sin(phase) + 0.3 * sin(2 * phase)
        }
    }

    private fun sweepClip(seed: Int, f0: Double, f1: Double, seconds: Double, amp: Double = 0.3) =
        clip(seed, sweep(f0, f1, (seconds * rate).toInt()), seconds, amp)

    private fun noiseClip(seed: Int, seconds: Double): ShortArray {
        val rnd = Random(seed * 31 + 7)
        return clip(seed, { rnd.nextDouble() * 2 - 1 }, seconds)
    }

    private fun model(): RecordingMatcher.Model {
        val takes = listOf(0.55, 0.60, 0.66).mapIndexed { i, s ->
            RecordingMatcher.extract(sweepClip(i + 1, 700.0, 1800.0, s))!!
        }
        val e = RecordingMatcher.enrol(takes)
        assertTrue("enrolment should succeed: $e", e is RecordingMatcher.Enrolment.Ok)
        return (e as RecordingMatcher.Enrolment.Ok).model
    }

    private fun heard(model: RecordingMatcher.Model, pcm: ShortArray, sensitivity: Double = 0.5): Boolean {
        val d = RecordingDetector(model, sensitivity)
        var hit = false
        var i = 0
        while (i < pcm.size) {
            val n = minOf(1024, pcm.size - i)
            if (d.process(pcm.copyOfRange(i, i + n), n)) hit = true
            i += n
        }
        return hit
    }

    @Test fun differentSounds_areNotHeard_evenAtFullSensitivity() {
        val m = model()
        assertFalse(heard(m, sweepClip(60, 1800.0, 700.0, 0.6), sensitivity = 1.0))
        assertFalse(heard(m, noiseClip(61, 0.6), sensitivity = 1.0))
    }

    @Test fun extract_findsTheSoundAndItsLength() {
        val frames = RecordingMatcher.extract(sweepClip(1, 700.0, 1800.0, 0.6))
        assertNotNull(frames)
        val seconds = frames!!.size * FeatureExtractor.HOP / rate.toDouble()
        assertTrue("length was $seconds s", seconds in 0.5..0.8)
    }

    /** Real mics start with a few ms of digital zeros before room noise arrives. */
    @Test fun extract_worksWhenTheMicStartsWithDigitalSilence() {
        val take = sweepClip(1, 700.0, 1800.0, 0.6)
        val pcm = ShortArray(1600) + take // 0.1 s of exact zeros first
        val frames = RecordingMatcher.extract(pcm)
        assertNotNull("sound should still be found", frames)
        val seconds = frames!!.size * FeatureExtractor.HOP / rate.toDouble()
        assertTrue("length was $seconds s", seconds in 0.5..0.8)
    }

    /** Noisier room (about -44 dBFS) after the digital zeros, with a quiet-ish voice. */
    @Test fun extract_worksInANoisierRoomAfterDigitalSilence() {
        val take = clip(5, sweep(700.0, 1800.0, 9600), 0.6, amp = 0.1, noiseAmp = 0.011)
        val frames = RecordingMatcher.extract(ShortArray(1600) + take)
        assertNotNull("sound should still be found", frames)
        val seconds = frames!!.size * FeatureExtractor.HOP / rate.toDouble()
        assertTrue("length was $seconds s (noise glued on?)", seconds in 0.5..0.8)
    }

    /** Quiet voice, about -52 dBFS, in a quiet room: below a fixed -50 dB gate. */
    @Test fun extract_worksForAQuietVoice() {
        val take = clip(6, sweep(700.0, 1800.0, 9600), 0.6, amp = 0.004, noiseAmp = 0.0002)
        assertNotNull("sound should still be found", RecordingMatcher.extract(take))
    }

    /**
     * What the S26 did: a 3 s take whose first 0.25 s is far quieter than the room (mic ramping
     * up), then room noise at about -50 dBFS, and a loud word (peak about -15 dB) at 1.2 s.
     */
    @Test fun extract_handlesMicStartUpRamp_inA3SecondTake() {
        val rnd = Random(9)
        val n = 3 * rate
        val word = sweep(700.0, 1800.0, 9600)
        val pcm = ShortArray(n) { i ->
            val noise = (rnd.nextDouble() * 2 - 1) * (if (i < 4000) 0.00005 else 0.005)
            val k = i - (1.2 * rate).toInt()
            val s = if (k in 0 until 9600) word(k) * 0.25 * minOf(1.0, k / 160.0, (9600 - k) / 160.0) else 0.0
            ((s + noise) * 32767).toInt().toShort()
        }
        val frames = RecordingMatcher.extract(pcm)
        assertNotNull("word should be found", frames)
        val seconds = frames!!.size * FeatureExtractor.HOP / rate.toDouble()
        assertTrue("length was $seconds s", seconds in 0.5..0.8)
    }

    @Test fun extract_silenceGivesNothing() {
        assertNull(RecordingMatcher.extract(ShortArray(rate * 2)))
    }

    @Test fun sameSound_isHeard() {
        assertTrue(heard(model(), sweepClip(42, 700.0, 1800.0, 0.62)))
    }

    /** Quieter AND faster scores ~1.75 spreads: over the 1.4 limit at 50%, under 1.8 at 100%. */
    @Test fun sameSound_quieterAndFaster_isHeardAtFullSensitivity() {
        val m = model()
        assertTrue(heard(m, sweepClip(43, 700.0, 1800.0, 0.5, amp = 0.1), sensitivity = 1.0))
    }

    @Test fun soundOfTheWrongLength_isNotCompared() {
        val m = model()
        assertFalse(heard(m, sweepClip(44, 700.0, 1800.0, 1.1), sensitivity = 1.0)) // ~1.8x longer
    }

    @Test fun differentSounds_areNotHeard() {
        val m = model()
        assertFalse("reverse sweep", heard(m, sweepClip(50, 1800.0, 700.0, 0.6)))
        assertFalse("noise burst", heard(m, noiseClip(51, 0.6)))
        assertFalse("steady tone", heard(m, sweepClip(52, 2500.0, 2500.0, 0.6)))
        assertFalse("much longer", heard(m, sweepClip(53, 700.0, 1800.0, 2.0)))
    }

    @Test fun enrol_asksToRedoATakeThatDoesntMatch() {
        val takes = listOf(
            RecordingMatcher.extract(sweepClip(1, 700.0, 1800.0, 0.6))!!,
            RecordingMatcher.extract(sweepClip(2, 700.0, 1800.0, 0.62))!!,
            RecordingMatcher.extract(noiseClip(3, 0.6))!!,
        )
        assertEquals(RecordingMatcher.Enrolment.Retake(2), RecordingMatcher.enrol(takes))
    }

    @Test fun storage_roundTrips() {
        val m = model()
        val back = RecordingMatcher.decode(RecordingMatcher.encode(m))
        assertEquals(m.base, back.base, 1e-9)
        assertEquals(m.templates.size, back.templates.size)
        assertEquals(m.templates[1].size, back.templates[1].size)
        assertEquals(m.templates[1][3][4], back.templates[1][3][4], 1e-4)
    }

    @Test fun dtw_identicalIsZero_andLengthMismatchIsInfinite() {
        val a = Array(20) { i -> DoubleArray(12) { k -> (i * k).toDouble() } }
        assertEquals(0.0, RecordingMatcher.dtw(a, a), 1e-9)
        assertTrue(RecordingMatcher.dtw(a, a.copyOfRange(0, 9)).isInfinite())
    }
}
