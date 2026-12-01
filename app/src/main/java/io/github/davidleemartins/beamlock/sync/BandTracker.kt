package io.github.davidleemartins.beamlock.sync

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/*
 * Finds and follows the CRT band in the camera preview.
 *
 * With an exposure of about half a refresh period, each frame shows part of the
 * CRT lit and part dark, with two sharp horizontal edges. If the camera's frame
 * rate doesn't exactly match the CRT, those edges creep up or down at a steady
 * rate. Measuring that rate (pixels per second) tells us how far off the timing
 * is, using the CRT itself as the reference instead of the phone's clock.
 *
 * Plain Kotlin (no Android) so it can be unit-tested.
 */
object BandTracker {

    /** Edge rows in a brightness profile (NaN when not found). */
    data class Edges(
        /** Lit above, dark below. */
        val falling: Double,
        /** Dark above, lit below. */
        val rising: Double,
        val contrast: Double,
    )

    data class Sample(val tMs: Long, val edges: Edges)

    data class Slope(
        val pxPerSec: Double,
        val points: Int,
        val spanSec: Double,
        val meanRow: Double,
        val edge: String,
    )

    /** Box-smooth a row profile. */
    fun smooth(p: FloatArray, radius: Int = 2): DoubleArray {
        val out = DoubleArray(p.size)
        for (i in p.indices) {
            var sum = 0.0
            var n = 0
            for (j in max(0, i - radius)..min(p.size - 1, i + radius)) { sum += p[j]; n++ }
            out[i] = sum / n
        }
        return out
    }

    /**
     * Find the falling and rising band edges in a row-brightness profile.
     * Rows within [margin] of the top/bottom are ignored (bezel). If a previous
     * edge position is known, only rows within [searchRadius] of it are
     * searched, which keeps the tracker on the moving band edge rather than a
     * static edge such as the screen border.
     */
    fun findEdges(
        profile: FloatArray,
        prevFalling: Double = Double.NaN,
        prevRising: Double = Double.NaN,
        searchRadius: Int = 30,
        margin: Double = 0.06,
        minContrast: Double = 30.0,
        /** Screen region to search (rows); null = use [margin]. Keeps the static screen border out. */
        region: IntRange? = null,
        /** Half-width of the gradient in rows; wider finds soft edges (the real band edge is soft). */
        span: Int = 2,
        smoothRadius: Int = 2,
    ): Edges {
        val p = smooth(profile, smoothRadius)
        val n = p.size
        val lo = max(span, region?.first ?: (n * margin).toInt())
        val hi = min(n - span - 1, region?.last ?: (n - (n * margin).toInt()))
        if (hi - lo < 10) return Edges(Double.NaN, Double.NaN, 0.0)
        var mx = -Double.MAX_VALUE
        var mn = Double.MAX_VALUE
        for (i in lo until hi) { mx = max(mx, p[i]); mn = min(mn, p[i]) }
        val contrast = mx - mn
        if (contrast < minContrast) return Edges(Double.NaN, Double.NaN, contrast)

        val g = DoubleArray(n)
        for (i in lo until hi) g[i] = p[i + span] - p[i - span]
        val threshold = 0.25 * contrast

        fun pick(prev: Double, sign: Int): Double {
            val a = if (prev.isFinite()) max(lo + 1, prev.toInt() - searchRadius) else lo + 1
            val b = if (prev.isFinite()) min(hi - 2, prev.toInt() + searchRadius) else hi - 2
            var best = -1
            var bestVal = threshold
            for (i in a..b) {
                val v = sign * g[i]
                if (v > bestVal) { bestVal = v; best = i }
            }
            if (best < 0) return Double.NaN
            // Centre of the gradient peak: weighted centroid of the contiguous rows
            // above half the peak. Handles soft (ramped) edges, whose gradient is a
            // plateau rather than a sharp spike.
            val half = bestVal / 2
            var l = best
            var r = best
            while (l - 1 >= lo && sign * g[l - 1] > half) l--
            while (r + 1 < hi && sign * g[r + 1] > half) r++
            var wsum = 0.0
            var w = 0.0
            for (i in l..r) { val v = sign * g[i] - half; wsum += v * i; w += v }
            return if (w > 0) wsum / w else best.toDouble()
        }
        return Edges(pick(prevFalling, -1), pick(prevRising, 1), contrast)
    }

    /**
     * Drift rate of the band from a series of samples: the least-squares slope
     * of the edge row over time, using the longest stretch where one edge was
     * tracked continuously (no gaps, no jumps over [maxStep] rows).
     */
    fun slope(samples: List<Sample>, maxStep: Double = 12.0, minPoints: Int = 10, minSpanSec: Double = 0.8): Slope? {
        var best: Slope? = null
        for (edge in listOf("falling", "rising")) {
            val v = samples.map { if (edge == "falling") it.edges.falling else it.edges.rising }
            var start = 0
            while (start < samples.size) {
                if (!v[start].isFinite()) { start++; continue }
                var end = start
                while (end + 1 < samples.size && v[end + 1].isFinite() && abs(v[end + 1] - v[end]) <= maxStep) end++
                val count = end - start + 1
                val span = (samples[end].tMs - samples[start].tMs) / 1000.0
                if (count >= minPoints && span >= minSpanSec) {
                    val ts = (start..end).map { samples[it].tMs / 1000.0 }
                    val ys = (start..end).map { v[it] }
                    val tm = ts.average()
                    val ym = ys.average()
                    var num = 0.0
                    var den = 0.0
                    for (i in ts.indices) { num += (ts[i] - tm) * (ys[i] - ym); den += (ts[i] - tm) * (ts[i] - tm) }
                    if (den > 0) {
                        val s = Slope(num / den, count, span, ym, edge)
                        if (best == null || s.points > best.points) best = s
                    }
                }
                start = end + 1
            }
        }
        return best
    }

    /** Mean edge row over samples (the edge with more valid samples), or NaN. */
    fun meanRow(samples: List<Sample>): Pair<String, Double> {
        val f = samples.map { it.edges.falling }.filter { it.isFinite() }
        val r = samples.map { it.edges.rising }.filter { it.isFinite() }
        return if (f.size >= r.size) "falling" to (if (f.isEmpty()) Double.NaN else f.average())
        else "rising" to r.average()
    }

    /**
     * Two-point calibration. The band drifts at a rate proportional to
     * (frame duration - CRT period). Measure the drift s0 at frame duration f0
     * and s1 at f0 + delta; the frame duration with zero drift is
     *   f* = f0 - s0 * delta / (s1 - s0).
     * Returns NaN if the two slopes are too close to tell apart.
     */
    fun zeroDriftFrameDuration(f0Ns: Long, s0: Double, deltaNs: Long, s1: Double): Double {
        val ds = s1 - s0
        if (abs(ds) < 1e-6) return Double.NaN
        return f0Ns - s0 * deltaNs / ds
    }

    /**
     * Pixels of band movement per microsecond of phase shift, from the same
     * two measurements: changing every frame by delta µs moves the band by
     * (s1 - s0) px/s at [fps] frames per second.
     */
    fun pxPerMicrosecond(s0: Double, s1: Double, deltaNs: Long, fps: Double): Double =
        (s1 - s0) / (deltaNs / 1000.0 * fps)

    /**
     * Where the CRT screen is, from a fast sweep: while the band moves quickly,
     * every row of the screen is lit at some point, while the bezel never is.
     * [maxProfile] is the brightest each row got during the sweep. Returns the
     * longest run of rows brighter than halfway between the darkest and
     * brightest rows, shrunk by [insetFraction] on each side, or null.
     */
    fun screenRegion(maxProfile: FloatArray, insetFraction: Double = 0.04): IntRange? {
        if (maxProfile.isEmpty()) return null
        val sorted = maxProfile.sorted()
        val dark = sorted[(sorted.size * 0.05).toInt()]
        val lit = sorted[(sorted.size * 0.90).toInt()]
        if (lit - dark < 40) return null
        val thr = dark + (lit - dark) / 2
        var bestStart = -1; var bestLen = 0; var start = -1
        for (i in maxProfile.indices) {
            if (maxProfile[i] > thr) {
                if (start < 0) start = i
                val len = i - start + 1
                if (len > bestLen) { bestLen = len; bestStart = start }
            } else start = -1
        }
        if (bestLen < maxProfile.size / 5) return null
        val inset = (bestLen * insetFraction).toInt()
        return (bestStart + inset)..(bestStart + bestLen - 1 - inset)
    }

    /**
     * Fraction of batches that should use setting B so the average drift is
     * zero, given drift sA with setting A and sB with setting B (opposite signs).
     */
    fun ditherFraction(sA: Double, sB: Double): Double {
        if (sA == sB) return 0.0
        return (sA / (sA - sB)).coerceIn(0.0, 1.0)
    }

    /** Spread [countB] B entries evenly over [length] slots (true = B). */
    fun spread(countB: Int, length: Int): List<Boolean> =
        (0 until length).map { i -> ((i + 1) * countB) / length > (i * countB) / length }

    /**
     * The leftover sliver at the sync exposure: a thin dark line on an otherwise
     * bright screen. Returns its centre (rows) inside [region], or NaN if there
     * is no line at least [minDepth] darker than the screen (or the dark area is
     * too wide to be the sliver).
     */
    fun findDip(
        profile: FloatArray,
        region: IntRange,
        smoothRadius: Int = 2,
        minDepth: Double = 0.2,
        maxWidthFraction: Double = 0.15,
    ): Double {
        val p = smooth(profile, smoothRadius)
        val lo = max(0, region.first)
        val hi = min(p.size - 1, region.last)
        if (hi - lo < 10) return Double.NaN
        val vals = (lo..hi).map { p[it] }.sorted()
        val base = vals[vals.size / 2]
        if (base <= 0) return Double.NaN
        var iMin = lo
        for (i in lo..hi) if (p[i] < p[iMin]) iMin = i
        val depth = (base - p[iMin]) / base
        if (depth < minDepth) return Double.NaN
        val halfDepth = minDepth / 2
        var l = iMin
        var r = iMin
        while (l - 1 >= lo && (base - p[l - 1]) / base > halfDepth) l--
        while (r + 1 <= hi && (base - p[r + 1]) / base > halfDepth) r++
        if (r - l + 1 > (hi - lo) * maxWidthFraction) return Double.NaN
        var ws = 0.0
        var w = 0.0
        for (i in l..r) { val v = base - p[i]; ws += v * i; w += v }
        return if (w > 0) ws / w else iMin.toDouble()
    }

    /**
     * Phase shift (µs, may be negative) that moves the band edge from [currentRow]
     * to [targetRow]. The band pattern repeats every refresh period, which is
     * |g| x period px on screen, so the shortest equivalent move is chosen.
     */
    fun parkShiftUs(currentRow: Double, targetRow: Double, gPxPerUs: Double, periodUs: Double): Double {
        val periodPx = abs(gPxPerUs) * periodUs
        var d = targetRow - currentRow
        if (periodPx > 0) {
            d = ((d + periodPx / 2) % periodPx + periodPx) % periodPx - periodPx / 2
        }
        return d / gPxPerUs
    }

    /**
     * Thin lines in a screen profile, found by color as well as brightness: on a
     * bright (or nearly clipped) screen the leftover sliver often shows as a red/cyan
     * line rather than a dark one. Each channel is compared with its own running
     * median (so slow shading doesn't count) and the three differences are added.
     *
     * Returns the centres of up to [maxLines] lines inside [region] that stand out by
     * [minRise] (0-765 scale). Static features such as the screen's curved edge can
     * show up here too; the caller tells them apart by whether they move when nudged.
     * A busy picture (game graphics) returns nothing rather than a guess.
     */
    fun findLines(
        r: FloatArray, g: FloatArray, b: FloatArray,
        region: IntRange,
        window: Int = 12,
        minRise: Double = 24.0,
        maxWidthFraction: Double = 0.15,
        maxLines: Int = 4,
    ): List<Double> = scanLines(r, g, b, region, window, minRise, maxWidthFraction, maxLines).lines

    /** Lines found, and whether the picture was too busy to tell (then [lines] is empty). */
    data class Scan(val lines: List<Double>, val busy: Boolean)

    /**
     * How line-like each position is: the summed per-channel difference from the local median
     * ([window] px each side), inside [region]; 0 outside. What [scanLines] picks lines from.
     */
    fun lineStrength(r: FloatArray, g: FloatArray, b: FloatArray, region: IntRange, window: Int = 12): DoubleArray {
        val n = r.size
        val lo = max(0, region.first)
        val hi = min(n - 1, region.last)
        fun highPass(p: FloatArray): DoubleArray {
            val sm = smooth(p, 1)
            return DoubleArray(n) { i ->
                if (i < lo || i > hi) 0.0 else {
                    val a = max(lo, i - window); val z = min(hi, i + window)
                    val local = (a..z).map { sm[it] }.sorted()
                    sm[i] - local[local.size / 2]
                }
            }
        }
        val hr = highPass(r); val hg = highPass(g); val hb = highPass(b)
        return DoubleArray(n) { abs(hr[it]) + abs(hg[it]) + abs(hb[it]) }
    }

    fun scanLines(
        r: FloatArray, g: FloatArray, b: FloatArray,
        region: IntRange,
        window: Int = 12,
        minRise: Double = 24.0,
        maxWidthFraction: Double = 0.15,
        maxLines: Int = 4,
    ): Scan {
        val n = r.size
        val lo = max(0, region.first)
        val hi = min(n - 1, region.last)
        if (hi - lo < 10) return Scan(emptyList(), false)
        val d = lineStrength(r, g, b, region, window)
        val used = BooleanArray(n)
        val out = ArrayList<Double>()
        val maxWidth = (hi - lo) * maxWidthFraction
        repeat(maxLines) {
            var iMax = -1
            for (i in lo..hi) if (!used[i] && (iMax < 0 || d[i] > d[iMax])) iMax = i
            if (iMax < 0 || d[iMax] < minRise) return@repeat
            var l = iMax; var rr = iMax
            while (l - 1 >= lo && !used[l - 1] && d[l - 1] > minRise / 2) l--
            while (rr + 1 <= hi && !used[rr + 1] && d[rr + 1] > minRise / 2) rr++
            for (i in max(lo, l - 3)..min(hi, rr + 3)) used[i] = true
            if (rr - l + 1 <= maxWidth) {
                var ws = 0.0; var w = 0.0
                for (i in l..rr) { ws += d[i] * i; w += d[i] }
                out += if (w > 0) ws / w else iMax.toDouble()
            }
        }
        val busy = (lo..hi).count { !used[it] && d[it] > minRise / 2 }
        if (busy > (hi - lo) * 0.05) return Scan(emptyList(), true)
        return Scan(out.sorted(), false)
    }

    /** The strongest line, or NaN (see [findLines]). */
    fun findLine(r: FloatArray, g: FloatArray, b: FloatArray, region: IntRange, minRise: Double = 24.0): Double =
        findLines(r, g, b, region, minRise = minRise, maxLines = 1).firstOrNull() ?: Double.NaN

    /**
     * Group line positions seen over several frames into steady lines: positions
     * within [tolerance] px are one line, which must show in at least [minFraction]
     * of [frames]. Returns the lines' mean positions.
     */
    fun clusterLines(perFrame: List<List<Double>>, tolerance: Double = 4.0, minFraction: Double = 0.3): List<Double> {
        val all = perFrame.flatten().sorted()
        if (all.isEmpty()) return emptyList()
        val need = max(2, (perFrame.size * minFraction).toInt())
        val out = ArrayList<Double>()
        var group = ArrayList<Double>()
        for (x in all) {
            if (group.isNotEmpty() && x - group.last() > tolerance) {
                if (group.size >= need) out += group.average()
                group = ArrayList()
            }
            group += x
        }
        if (group.size >= need) out += group.average()
        return out
    }
}
