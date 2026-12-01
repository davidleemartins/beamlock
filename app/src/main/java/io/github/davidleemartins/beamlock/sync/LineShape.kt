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
