package io.github.davidleemartins.beamlock.sync

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The sliver is a timing boundary, so it crosses the whole width of the screen. Glare,
 * bezel reflections and picture details mostly don't. A line found in the main (middle)
 * profile only counts if it also stands out in a strip near each side of the screen,
 * where the camera's roll puts it.
 *
 * Works on line-strength profiles ([BandTracker.lineStrength]) rather than on lists of
 * lines: 0.8.6–0.8.11 matched line lists, and in 4 of 5 TV locks the side strips' line
 * finder came back empty or "busy" (moiré) and the check never turned on. Here a strip
 * only has to show a peak near the expected place that stands out from its own noise.
 *
 * [leftOffset] and [rightOffset]: where the sliver sits in each side strip relative to
 * the main profile, measured on the real sliver during calibration. Pure Kotlin, unit-tested.
 */
class LineShape(val leftOffset: Double, val rightOffset: Double, val tolerancePx: Double = 6.0) {

    /** Whether a line at [x] stands out in a side strip's [strength] near x + [offset]. */
    fun showsIn(strength: DoubleArray, x: Double, offset: Double, region: IntRange): Boolean {
        val c = x + offset
        val p = peak(strength, (c - tolerancePx).toInt(), (c + tolerancePx).toInt(), region) ?: return false
        return strength[p] >= threshold(strength, region)
    }

    fun crosses(x: Double, left: DoubleArray, right: DoubleArray, region: IntRange): Boolean =
        showsIn(left, x, leftOffset, region) && showsIn(right, x, rightOffset, region)

    companion object {
        /** A peak must clear the strip's typical level by this many median deviations, and this absolute rise. */
        const val NOISE_K = 6.0
        const val MIN_RISE = 12.0

        fun threshold(strength: DoubleArray, region: IntRange): Double {
            val lo = max(0, region.first); val hi = min(strength.size - 1, region.last)
            if (hi <= lo) return Double.POSITIVE_INFINITY
            val v = (lo..hi).map { strength[it] }.sorted()
            val med = v[v.size / 2]
            val mad = v.map { abs(it - med) }.sorted()[v.size / 2]
            return max(med + NOISE_K * mad, med + MIN_RISE)
        }

        /** Too busy to rule anything out: over a quarter of the strip already looks line-like. */
        fun unreadable(strength: DoubleArray, region: IntRange): Boolean {
            val lo = max(0, region.first); val hi = min(strength.size - 1, region.last)
            if (hi <= lo) return true
            return (lo..hi).count { strength[it] > MIN_RISE } > (hi - lo + 1) / 4
        }

        fun peak(strength: DoubleArray, from: Int, to: Int, region: IntRange): Int? {
            val lo = max(max(0, region.first), from); val hi = min(min(strength.size - 1, region.last), to)
            if (hi < lo) return null
            return (lo..hi).maxBy { strength[it] }
        }

        /**
         * Offsets from frames where the sliver was at [mainPositions] in the main profile, with
         * each side strip's strength profile. A frame counts if both strips have a peak that
         * stands out within [searchPx] of the sliver. Needs [minFrames]; null otherwise.
         */
        fun measure(mainPositions: List<Double>, left: List<DoubleArray>, right: List<DoubleArray>, region: IntRange,
                    searchPx: Double = 30.0, minFrames: Int = 5): LineShape? {
            val oL = ArrayList<Double>(); val oR = ArrayList<Double>()
            for (i in mainPositions.indices) {
                val x = mainPositions[i]
                val a = (x - searchPx).toInt(); val z = (x + searchPx).toInt()
                val l = peak(left[i], a, z, region)?.takeIf { left[i][it] >= threshold(left[i], region) } ?: continue
                val r = peak(right[i], a, z, region)?.takeIf { right[i][it] >= threshold(right[i], region) } ?: continue
                oL += l - x; oR += r - x
            }
            if (oL.size < minFrames) return null
            return LineShape(oL.sorted()[oL.size / 2], oR.sorted()[oR.size / 2])
        }
    }
}

/**
 * [LineShape] applied in the hold, with two safeguards from the 0.8.9 test, where the
 * check threw out the real sliver (532 times in 30 s) and the hold never saw it:
 *  - a side strip too busy to read (e.g. moiré) can't rule a line out, so the line is kept;
 *  - if the check rejects nearly every line it's shown for a while, it's the check that's
 *    wrong, not the picture: it turns itself off.
 */
class ShapeFilter(private val shape: LineShape, private val windowMs: Long = 10_000) {
    var enabled = true; private set
    var rejected = 0; private set
    var kept = 0; private set
    var unreadable = 0; private set
    private var windowStart = -1L
    private var winSeen = 0
    private var winRejected = 0

    /** Lines of [main] to keep, given the side strips' strength profiles. */
    fun filter(main: List<Double>, left: DoubleArray, right: DoubleArray, region: IntRange, now: Long): List<Double> {
        if (!enabled || main.isEmpty()) return main
        if (windowStart < 0 || now - windowStart > windowMs) { windowStart = now; winSeen = 0; winRejected = 0 }
        if (LineShape.unreadable(left, region) || LineShape.unreadable(right, region)) { unreadable += main.size; kept += main.size; return main }
        val keep = main.filter { shape.crosses(it, left, right, region) }
        val bad = main.size - keep.size
        rejected += bad; kept += keep.size
        winSeen += main.size; winRejected += bad
        if (winSeen >= MIN_SEEN && winRejected > winSeen * 0.85) { enabled = false; return main }
        return keep
    }

    fun resetCounts() { rejected = 0; kept = 0; unreadable = 0 }

    companion object { const val MIN_SEEN = 60 }
}
