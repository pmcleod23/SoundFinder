package com.mcleod.soundfinder

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * Decides "the phone has been picked up" from raw accelerometer samples (m/s^2, incl. gravity).
 *
 * Mechanism:
 *  - A low-pass filter (time constant smoothingMs) keeps the slow part of the signal:
 *    gravity's direction plus deliberate hand motion. The alarm's own vibration is fast and
 *    zero-mean, so it is largely filtered out.
 *  - After settleMs the filtered vector is frozen as the "resting" baseline.
 *  - Picked up = for at least sustainMs, either
 *      * the gravity direction has tilted more than tiltThresholdDeg from rest, or
 *      * the overall magnitude has moved more than accelDelta from rest (lifting it flat).
 *    Spinning the phone flat on a table (yaw) doesn't change gravity's direction, so it's ignored.
 *
 * Pure Kotlin so it is unit-tested on the PC.
 */
class PickupDetector(
    private val tiltThresholdDeg: Double = 25.0,
    private val accelDelta: Double = 1.5,
    private val settleMs: Double = 500.0,
    private val smoothingMs: Double = 150.0,
    private val sustainMs: Double = 100.0,
) {
    private var startNs = -1L
    private var lastNs = 0L
    private val f = DoubleArray(3)
    private var base: DoubleArray? = null
    private var aboveSinceNs = -1L

    /** Returns true once the phone is judged picked up. */
    fun onSample(tNs: Long, x: Double, y: Double, z: Double): Boolean {
        if (startNs < 0) {
            startNs = tNs; lastNs = tNs
            f[0] = x; f[1] = y; f[2] = z
            return false
        }
        val dt = (tNs - lastNs) / 1e9
        lastNs = tNs
        if (dt <= 0) return false
        val a = dt / (smoothingMs / 1000.0 + dt)
        f[0] += a * (x - f[0]); f[1] += a * (y - f[1]); f[2] += a * (z - f[2])

        val elapsedMs = (tNs - startNs) / 1e6
        if (elapsedMs < settleMs) return false
        val b = base ?: f.copyOf().also { base = it; return false }

        val moved = tiltDeg(f, b) >= tiltThresholdDeg || abs(norm(f) - norm(b)) >= accelDelta
        if (!moved) { aboveSinceNs = -1L; return false }
        if (aboveSinceNs < 0) aboveSinceNs = tNs
        return (tNs - aboveSinceNs) / 1e6 >= sustainMs
    }

    private fun norm(v: DoubleArray) = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])

    private fun tiltDeg(v: DoubleArray, w: DoubleArray): Double {
        val d = norm(v) * norm(w)
        if (d == 0.0) return 0.0
        val c = ((v[0] * w[0] + v[1] * w[1] + v[2] * w[2]) / d).coerceIn(-1.0, 1.0)
        return Math.toDegrees(acos(c))
    }
}
