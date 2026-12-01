package io.github.davidleemartins.beamlock.sync

import kotlin.math.abs

/**
 * The sliver is a timing boundary, so it crosses the whole width of the screen. Glare,
 * bezel reflections and picture details mostly don't. A line found in the main (middle)
 * profile only counts if it also shows in a strip near each side of the screen, where the
 * camera's roll puts it.
 *
 * [leftOffset] and [rightOffset] are where the sliver appears in the side strips relative
 * to the main profile, measured on the real sliver during calibration (they absorb roll
 * and lens distortion). Pure Kotlin, unit-tested.
 */
class LineShape(val leftOffset: Double, val rightOffset: Double, val tolerancePx: Double = 6.0) {

    /** The lines in [main] that also appear in both side strips at the expected places. */
    fun fullWidth(main: List<Double>, left: List<Double>, right: List<Double>): List<Double> =
        main.filter { x -> crosses(x, left, right) }

    fun crosses(x: Double, left: List<Double>, right: List<Double>): Boolean =
        left.any { abs(it - (x + leftOffset)) <= tolerancePx } && right.any { abs(it - (x + rightOffset)) <= tolerancePx }

    companion object {
        /**
         * Measure the offsets from frames where the sliver was seen at [mainPositions] in the
         * main profile, with the lines found in each side strip. Needs [minFrames] frames with
         * a match on both sides within [searchPx]; null if the sliver couldn't be followed.
         */
        fun measure(mainPositions: List<Double>, left: List<List<Double>>, right: List<List<Double>>,
                    searchPx: Double = 30.0, minFrames: Int = 5): LineShape? {
            val oL = ArrayList<Double>(); val oR = ArrayList<Double>()
            for (i in mainPositions.indices) {
                val x = mainPositions[i]
                val l = left[i].minByOrNull { abs(it - x) }?.takeIf { abs(it - x) <= searchPx } ?: continue
                val r = right[i].minByOrNull { abs(it - x) }?.takeIf { abs(it - x) <= searchPx } ?: continue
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
 *  - a side strip that's unreadable (too busy, e.g. moiré) can't rule a line out, so the
 *    line is kept;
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

    /** Lines of [main] to keep, given the side strips' lines and whether each strip was too busy to read. */
    fun filter(main: List<Double>, left: List<Double>, leftBusy: Boolean, right: List<Double>, rightBusy: Boolean, now: Long): List<Double> {
        if (!enabled || main.isEmpty()) return main
        if (windowStart < 0 || now - windowStart > windowMs) { windowStart = now; winSeen = 0; winRejected = 0 }
        if (leftBusy || rightBusy) { unreadable += main.size; kept += main.size; return main }
        val keep = main.filter { shape.crosses(it, left, right) }
        val bad = main.size - keep.size
        rejected += bad; kept += keep.size
        winSeen += main.size; winRejected += bad
        if (winSeen >= MIN_SEEN && winRejected > winSeen * 0.85) { enabled = false; return main }
        return keep
    }

    fun resetCounts() { rejected = 0; kept = 0; unreadable = 0 }

    companion object { const val MIN_SEEN = 60 }
}
