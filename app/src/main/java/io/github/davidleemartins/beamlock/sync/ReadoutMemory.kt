package io.github.davidleemartins.beamlock.sync

import kotlin.math.abs

/**
 * How far the line moves per µs of phase (px/µs) is the camera's readout speed: a fixed
 * property of the phone and preview size, the same at every lock. Each lock measures it
 * two ways (two-point drift, and the sliver steps), and both scatter: across David's first
 * 12 locks the two-point value ran from 0.032 to 0.047 px/µs and the step medians from
 * 0.028 to 0.045. So the app remembers every lock's readings and uses the median of all
 * of them, which no single bad reading can move far. Pure Kotlin; storage is passed in.
 */
class ReadoutMemory(private val load: () -> List<Double>, private val save: (List<Double>) -> Unit) {

    fun values(): List<Double> = load()

    /** Median of what's remembered, once there are at least [MIN_LOCKS] readings. */
    fun median(): Double? = values().takeIf { it.size >= MIN_LOCKS }?.let { med(it) }

    /**
     * Whether a fresh reading is believable. With nothing remembered yet, only the sign and a
     * wide range are checked; after that it must be within 0.6–1.6× of the median. A lock on
     * game graphics in the 0.8.10 test read 0.200, six times the usual.
     */
    fun plausible(v: Double): Boolean {
        if (!v.isFinite() || abs(v) < 0.005 || abs(v) > 0.12) return false
        val m = median() ?: return true
        return v * m > 0 && abs(v) >= abs(m) * 0.6 && abs(v) <= abs(m) * 1.6
    }

    /** The value to use: the median of what's remembered plus this lock's readings. */
    fun choose(vararg fresh: Double): Double {
        val all = values() + fresh.filter { it.isFinite() && it != 0.0 }
        return med(all)
    }

    /** Remember this lock's readings (the newest [KEEP] are kept). */
    fun remember(vararg fresh: Double) {
        save((values() + fresh.filter { it.isFinite() && it != 0.0 }).takeLast(KEEP))
    }

    companion object {
        const val MIN_LOCKS = 3
        const val KEEP = 30
        fun med(xs: List<Double>): Double = xs.sorted().let { s -> if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2 }
        fun parse(s: String?): List<Double> = s.orEmpty().split(',').mapNotNull { it.trim().toDoubleOrNull() }
        fun format(xs: List<Double>): String = xs.joinToString(",") { "%.6f".format(java.util.Locale.ROOT, it) }
    }
}
