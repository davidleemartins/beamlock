package io.github.davidleemartins.beamlock.sync

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

/*
 * Small, Android-free pieces of the sync logic, kept here so they can be unit-tested.
 */

/** A refresh-rate preset. Values are starting points; calibration measures the exact rate. */
data class RefreshPreset(val name: String, val group: String, val hz: Double)

object Presets {
    val all = listOf(
        RefreshPreset("NES / SNES", "Consoles", 60.0988),
        RefreshPreset("Genesis / Mega Drive", "Consoles", 59.9227),
        RefreshPreset("NTSC standard", "Video", 59.94),
        RefreshPreset("PAL standard", "Video", 50.0),
        RefreshPreset("VGA 60 Hz", "Computer", 59.94),
        RefreshPreset("VGA 70 Hz (DOS)", "Computer", 70.086),
        RefreshPreset("VGA 75 Hz", "Computer", 75.0),
        RefreshPreset("VGA 85 Hz", "Computer", 85.0),
    )

    /** Rates the camera can follow: one frame per refresh must be at least 1/120 s. */
    val range = 45.0..118.0

    fun label(hz: Double) = "%.2f Hz".format(hz)
}

object SyncMath {

    /** Desired sign of the remaining drift: lengthening frames must be what corrects it. */
    fun desiredDriftSign(g: Double): Double = -sign(g)

    /**
     * How many of [n] batches should use setting B (drift [sB]) instead of A (drift [sA])
     * so the remaining drift is close to [target] px/s and has the same sign as [target].
     *
     * At the sync exposure the camera can only make frames longer, never shorter, so
     * the remaining drift is biased to the side that lengthening corrects.
     */
    fun mixCount(sA: Double, sB: Double, n: Int, target: Double): Int {
        if (sA == sB) return 0
        val exact = (target - sA) * n / (sB - sA)
        val candidates = listOf(floor(exact), ceil(exact)).map { it.toInt().coerceIn(0, n) }.distinct()
        fun drift(c: Int) = sA + (sB - sA) * c / n
        val sameSign = candidates.filter { sign(drift(it)) == sign(target) }
        val pool = sameSign.ifEmpty { candidates }
        return pool.minBy { abs(drift(it) - target) }
    }

    /** Which way to move the B-count to push the drift toward [wantSign]. */
    fun mixStep(sA: Double, sB: Double, wantSign: Double): Int =
        (wantSign * sign(sB - sA)).roundToInt()

    /** Next ISO for auto brightness, aiming the bright part of the screen at [target] (0-255). */
    fun nextIso(iso: Int, bright: Double, target: Double, range: IntRange): Int {
        val next = when {
            bright >= 250 -> iso / 2.0
            bright < 4 -> iso * 4.0
            else -> iso * (target / bright)
        }
        return next.roundToInt().coerceIn(range.first, range.last)
    }

    /** Value at [fraction] (0-1) of the sorted values. */
    fun percentile(values: FloatArray, fraction: Double): Double {
        if (values.isEmpty()) return Double.NaN
        val s = values.sorted()
        return s[min(s.size - 1, max(0, (s.size * fraction).toInt()))].toDouble()
    }
}

/**
 * Turns encoder timestamps into an evenly spaced frame index.
 *
 * In high-speed mode the camera reports frames in batches of two and invents the
 * second frame's timestamp (1/120 s after the first), so raw timestamps alternate
 * between short and long gaps. Every real frame is one [periodNs] apart, so the
 * index is the timestamp rounded to whole periods, biased so an invented
 * timestamp (up to half a period early) still lands on its own slot. Indexes only
 * ever increase; a dropped frame leaves a gap instead of shifting everything.
 */
class FrameClock(private val periodNs: Double) {
    private var anchorUs = Long.MIN_VALUE
    private var anchorIndex = 0L
    private var last = -1L

    fun indexOf(ptsUs: Long): Long {
        if (anchorUs == Long.MIN_VALUE) anchorUs = ptsUs
        val x = anchorIndex + (ptsUs - anchorUs) * 1000.0 / periodNs
        var i = floor(x + 0.75).toLong()
        if (i <= last) i = last + 1
        last = i
        // Re-anchor on frames with real timestamps (close to a whole period) so a
        // tiny error in periodNs can't build up over a long recording.
        if (abs(x - i) < 0.15) { anchorUs = ptsUs; anchorIndex = i }
        return i
    }

    fun ptsUsOf(index: Long): Long = (index * periodNs / 1000.0).toLong()
}
