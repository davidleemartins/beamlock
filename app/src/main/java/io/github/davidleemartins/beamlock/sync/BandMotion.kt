package io.github.davidleemartins.beamlock.sync

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Band speed that doesn't care what's on the screen.
 *
 * Calibration today watches the band's edges, so it needs a plain picture: on game
 * graphics the picture's own edges look just like band edges. But the band is the
 * only thing that *moves* while the camera runs off-speed. Dividing each row by the
 * brightest it got over the last second or two cancels the picture (a bright row
 * stays bright, a dark row stays dark) and leaves only the band's light and shadow.
 * Comparing consecutive frames of that normalised profile by cross-correlation gives
 * how far the band moved, whatever the picture.
 *
 * This works when the band moves fast enough to pass over every row within the window
 * (run the camera well off-speed, e.g. ±100 µs per frame at 60 Hz), and when the
 * picture itself moves slowly. Pure Kotlin so it can be tested without a phone.
 */
object BandMotion {

    /** Each row divided by its brightest value over all [profiles]; rows that are always dark become 0 and are ignored. */
    fun normalise(profiles: List<FloatArray>, minBright: Float = 12f): List<DoubleArray> {
        val n = profiles.first().size
        val mx = FloatArray(n)
        for (p in profiles) for (i in 0 until n) mx[i] = max(mx[i], p[i])
        return profiles.map { p -> DoubleArray(n) { i -> if (mx[i] < minBright) Double.NaN else p[i] / mx[i].toDouble() } }
    }

    /**
     * Shift (px, sub-pixel) that best maps profile [a] onto [b] within [region], searching
     * ±[maxShift]. Returns NaN if there isn't enough overlap or contrast.
     */
    fun shift(a: DoubleArray, b: DoubleArray, region: IntRange, maxShift: Int): Double {
        val lo = max(0, region.first); val hi = min(a.size - 1, region.last)
        fun score(s: Int): Double {
            var sum = 0.0; var n = 0; var ma = 0.0; var mb = 0.0
            for (i in lo..hi) { val j = i + s; if (j < lo || j > hi || a[i].isNaN() || b[j].isNaN()) continue; ma += a[i]; mb += b[j]; n++ }
            if (n < (hi - lo) / 3) return Double.NaN
            ma /= n; mb /= n
            var va = 0.0; var vb = 0.0
            for (i in lo..hi) { val j = i + s; if (j < lo || j > hi || a[i].isNaN() || b[j].isNaN()) continue
                val x = a[i] - ma; val y = b[j] - mb; sum += x * y; va += x * x; vb += y * y }
            return if (va <= 1e-9 || vb <= 1e-9) Double.NaN else sum / kotlin.math.sqrt(va * vb)
        }
        val scores = (-maxShift..maxShift).map { score(it) }
        var best = -1
        for (k in scores.indices) if (!scores[k].isNaN() && (best < 0 || scores[k] > scores[best])) best = k
        if (best < 0 || scores[best] < 0.3) return Double.NaN
        // Parabolic refinement around the peak.
        val s0 = best - maxShift
        if (best == 0 || best == scores.lastIndex || scores[best - 1].isNaN() || scores[best + 1].isNaN()) return s0.toDouble()
        val y1 = scores[best - 1]; val y2 = scores[best]; val y3 = scores[best + 1]
        val den = y1 - 2 * y2 + y3
        return if (abs(den) < 1e-12) s0.toDouble() else s0 + 0.5 * (y1 - y3) / den
    }

    /**
     * Log-ratio of consecutive frames: ln(frame k) - ln(frame k-1) per row. The picture
     * cancels (if it barely moved between frames, 1/20 s apart) and what's left is where
     * the band's edges moved: a positive spike where a row lit up, negative where it went
     * dark. Works on scrolling pictures too, unlike dividing by a long-window maximum.
     */
    fun logRatios(profiles: List<FloatArray>, floor: Float = 3f): List<DoubleArray> =
        (1 until profiles.size).map { k ->
            val a = profiles[k - 1]; val b = profiles[k]
            DoubleArray(a.size) { i -> kotlin.math.ln((b[i] + floor).toDouble()) - kotlin.math.ln((a[i] + floor).toDouble()) }
        }

    /**
     * Band speed (px/s) from consecutive preview profiles taken at [timesSec], or NaN:
     * the shift between consecutive log-ratio profiles, median over the window.
     */
    fun velocity(profiles: List<FloatArray>, timesSec: List<Double>, region: IntRange, maxShift: Int = 40): Double {
        if (profiles.size < 5) return Double.NaN
        val lr = logRatios(profiles)
        val v = ArrayList<Double>()
        for (k in 1 until lr.size) {
            val dt = timesSec[k + 1] - timesSec[k]
            if (dt <= 0) continue
            val s = shift(lr[k - 1], lr[k], region, maxShift)
            if (!s.isNaN()) v += s / dt
        }
        if (v.size < 3) return Double.NaN
        return v.sorted()[v.size / 2]
    }

    /**
     * Find the sliver over any picture with a known nudge: average the screen profile
     * just before ([beforeRgb]) and just after ([afterRgb]) moving the sliver by
     * [movePx]. The picture cancels in the log-ratio; the sliver leaves a feature where
     * it was and one where it went, [movePx] apart. Returns the sliver's new position,
     * or NaN if no such pair stands out (hidden, or the picture changed too much).
     */
    fun locateByNudge(
        beforeRgb: Triple<FloatArray, FloatArray, FloatArray>,
        afterRgb: Triple<FloatArray, FloatArray, FloatArray>,
        region: IntRange,
        movePx: Double,
        minRise: Double = 0.12,
    ): Double {
        val n = beforeRgb.first.size
        val lo = max(0, region.first); val hi = min(n - 1, region.last)
        val d = DoubleArray(n)
        for (i in lo..hi) {
            var acc = 0.0
            for ((a, b) in listOf(beforeRgb.first to afterRgb.first, beforeRgb.second to afterRgb.second, beforeRgb.third to afterRgb.third))
                acc += abs(kotlin.math.ln(b[i] + 3.0) - kotlin.math.ln(a[i] + 3.0))
            d[i] = acc
        }
        // Remove slow changes (exposure, picture fades) with a running median.
        val hp = DoubleArray(n) { i ->
            if (i < lo || i > hi) 0.0 else {
                val w = (max(lo, i - 12)..min(hi, i + 12)).map { d[it] }.sorted()
                d[i] - w[w.size / 2]
            }
        }
        val peaks = (lo + 1 until hi).filter { hp[it] > minRise && hp[it] >= hp[it - 1] && hp[it] >= hp[it + 1] }
        var best: Pair<Int, Int>? = null; var bestScore = 0.0
        for (a in peaks) for (b in peaks) {
            if (b == a) continue
            val sep = (b - a).toDouble()
            if (abs(sep - movePx) <= max(4.0, abs(movePx) * 0.25)) {
                val sc = hp[a] + hp[b]
                if (sc > bestScore) { bestScore = sc; best = a to b }
            }
        }
        return best?.second?.toDouble() ?: Double.NaN
    }
}
