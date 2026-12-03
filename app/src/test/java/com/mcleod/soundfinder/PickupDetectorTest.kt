package com.mcleod.soundfinder

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class PickupDetectorTest {

    private val g = 9.81
    private val stepNs = 20_000_000L // 50 Hz, roughly SENSOR_DELAY_GAME

    /** Feeds `seconds` of samples from `sample(tSeconds)`; returns the time it fired, or null. */
    private fun firesAt(seconds: Double, sample: (Double) -> DoubleArray): Double? {
        val d = PickupDetector()
        var t = 0L
        while (t / 1e9 <= seconds) {
            val v = sample(t / 1e9)
            if (d.onSample(t, v[0], v[1], v[2])) return t / 1e9
            t += stepNs
        }
        return null
    }

    @Test fun flatOnTable_vibrating_doesNotFire() {
        val rnd = Random(1)
        // +-2 m/s^2 random shake on every axis: a buzzing phone on a hard table
        val fired = firesAt(10.0) {
            doubleArrayOf(rnd.nextDouble(-2.0, 2.0), rnd.nextDouble(-2.0, 2.0), g + rnd.nextDouble(-2.0, 2.0))
        }
        assertTrue("fired at $fired", fired == null)
    }

    @Test fun spunFlatOnTable_doesNotFire() {
        // Yaw only: gravity stays on z. Device-frame x/y see no gravity change.
        assertTrue(firesAt(5.0) { doubleArrayOf(0.0, 0.0, g) } == null)
    }

    @Test fun tiltedUp45deg_fires() {
        // At rest for 1 s, then tilted to 45 deg over 0.5 s (picking it up to look at it)
        val fired = firesAt(3.0) { t ->
            val angle = when {
                t < 1.0 -> 0.0
                t < 1.5 -> (t - 1.0) / 0.5 * PI / 4
                else -> PI / 4
            }
            doubleArrayOf(0.0, g * sin(angle), g * cos(angle))
        }
        assertTrue("didn't fire", fired != null && fired > 1.0 && fired < 2.0)
    }

    @Test fun liftedStraightUpFlat_fires() {
        // At rest, then 3 m/s^2 upward for 0.35 s, then decelerating
        val fired = firesAt(3.0) { t ->
            val up = when {
                t in 1.0..1.35 -> 3.0
                t in 1.35..1.7 -> -3.0
                else -> 0.0
            }
            doubleArrayOf(0.0, 0.0, g + up)
        }
        assertTrue("didn't fire", fired != null && fired > 1.0)
    }

    @Test fun pickedUpWhileVibrating_fires() {
        val rnd = Random(3)
        val fired = firesAt(3.0) { t ->
            val angle = if (t < 1.0) 0.0 else minOf((t - 1.0) / 0.4, 1.0) * PI / 3
            doubleArrayOf(
                rnd.nextDouble(-2.0, 2.0),
                g * sin(angle) + rnd.nextDouble(-2.0, 2.0),
                g * cos(angle) + rnd.nextDouble(-2.0, 2.0)
            )
        }
        assertTrue("didn't fire", fired != null && fired > 1.0)
    }

    @Test fun doesNotFireDuringSettle() {
        // Even a big tilt in the first 0.5 s just becomes the baseline
        assertFalse(firesAt(0.45) { t -> doubleArrayOf(0.0, g * sin(t * 2), g * cos(t * 2)) } != null)
    }
}
