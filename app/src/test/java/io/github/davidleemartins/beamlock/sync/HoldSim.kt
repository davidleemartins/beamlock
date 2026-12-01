package io.github.davidleemartins.beamlock.sync

import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * A simulated CRT and camera behind [HoldIo], so the app's own [Holder] can be run for
 * minutes of virtual time. It models what real tests have shown about the camera:
 *
 *  - A phase shift only lands at the next round of the repeating burst (the 60-batch mix
 *    pattern, ~2 s): the 0.8.1/0.8.2 tests showed separate nudges ~2 s apart.
 *  - A shift sent as several batches moves the line through the in-between positions,
 *    one batch (~33 ms) each; those count as visible if they're on screen.
 *  - Lengthening a frame by more than [Truth.maxExtendUsPerFrame] is capped (unknown on
 *    the Fairphone; the Camera check measures it); shortening may not work at all.
 *  - The real sensitivity [Truth.gs] and drift differ from what calibration measured; the
 *    drift wanders.
 *  - Lines are only found on plain pictures, inside the search region, a little noisily;
 *    static features (screen edge, glare) show as lines too. Over busy pictures the probe
 *    finds the sliver if it's on screen, and sometimes something that isn't.
 *
 * Positions are preview pixels on the engine's axis. All times are virtual.
 */
class HoldSim(val truth: Truth, val belief: Belief, seed: Int = 1) {

    data class Truth(
        val gs: Double,                      // real px per µs
        val periodUs: Double = 16648.3,
        val startPos: Double,                // where the sliver really is when the hold starts
        val drift: Double,                   // px/s at the start
        /** px/s per sqrt(s). A guess, and pessimistic for two crystal clocks (0.5 px/s over 10 min is ~15 ppm); not yet measured. */
        val driftWalk: Double = 0.02,
        val roundMs: Long = 2000,            // repeating burst round
        val batchMs: Double = 33.3,
        val maxExtendUsPerFrame: Double = Double.POSITIVE_INFINITY,
        /** How far a frame can really be shortened per frame, µs (0 = not at all). */
        val shortenCapUs: Double = 1000.0,
        val screen: IntRange,
        val region: IntRange,
        val statics: List<Double> = emptyList(),
        /** (start s, plain) segments, repeating with the last segment's end as the period. */
        val picture: List<Pair<Double, Boolean>> = listOf(0.0 to true),
        val pictureLoopS: Double = Double.POSITIVE_INFINITY,
        val sightNoisePx: Double = 1.5,
        /** 0.8: in the 0.8.4 and 0.8.10 TV logs nearly every probe "saw something" that a second probe didn't confirm. */
        val probeFalseRate: Double = 0.8,
        val missRate: Double = 0.05,          // a plain-picture look that misses the line anyway
        /** Features that look like lines, don't move with nudges, wander (e.g. with focus) and come and go. */
        val falseFeatures: List<FalseFeature> = emptyList(),
        /** With the shape check on: share of looks a look-alike still gets through, and the sliver doesn't. */
        val shapeLeak: Double = 0.1,
        val shapeMiss: Double = 0.05,
    )

    /** A line-like feature at [centre] ± [wander] px (period [periodS]), seen in [showRate] of plain looks. */
    data class FalseFeature(val centre: Double, val wander: Double = 0.0, val periodS: Double = 40.0, val showRate: Double = 0.6,
                            /** Crosses the whole screen width like the sliver (passes the shape check). */
                            val fullWidth: Boolean = false)

    data class Belief(
        val gs: Double,
        val periodUs: Double = 16648.3,
        val screen: IntRange,
        val drift: Double,
        val driftSigma: Double,
        /** Shortening the app will use, µs a frame (0 = off), as calibration measured it. */
        val shortenUs: Double,
        /** Holder's probe interval (off by default, as in the app). */
        val probeEveryMs: Long = Long.MAX_VALUE,
        val staticMarks: List<Double> = emptyList(),
        /** The app's look-alike check (LineShape) is on. */
        val shapeCheck: Boolean = false,
        val needSteady: Boolean = true,
    )

    private val rnd = Random(seed)
    private var clock = 0L
    private var end = Long.MAX_VALUE
    private val cycle = abs(truth.gs) * truth.periodUs
    private var pos = truth.startPos      // unwrapped
    private var drift = truth.drift
    private val roundPhase = rnd.nextLong(truth.roundMs)
    val log = ArrayList<String>()

    // Results
    var visibleMs = 0.0; private set
    var episodes = 0; private set
    var longestEpisodeMs = 0.0; private set
    private var inEpisode = 0.0
    var shifts = 0; private set
    var longWayShifts = 0; private set

    class Done : kotlinx.coroutines.CancellationException("sim over")

    /** Wrapped into the window that starts at the screen's first row. */
    fun truePos(): Double {
        val s0 = truth.screen.first.toDouble()
        val r = (pos - s0) % cycle
        return s0 + if (r < 0) r + cycle else r
    }

    fun onScreen(p: Double = truePos()) = p >= truth.screen.first && p <= truth.screen.last

    private fun plain(atMs: Long): Boolean {
        var s = atMs / 1000.0
        if (truth.pictureLoopS.isFinite()) s %= truth.pictureLoopS
        return truth.picture.last { it.first <= s }.second
    }

    private fun account(dtMs: Double, visible: Boolean) {
        if (visible) { visibleMs += dtMs; if (inEpisode == 0.0) { episodes++; log += "%7.2f  [sim] line on screen at %.0f (plain %s)".format(clock / 1000.0, truePos(), plain(clock)) }; inEpisode += dtMs; longestEpisodeMs = maxOf(longestEpisodeMs, inEpisode) }
        else { if (inEpisode > 0) log += "%7.2f  [sim] line hidden after %.1f s".format(clock / 1000.0, inEpisode / 1000); inEpisode = 0.0 }
    }

    /** Let virtual time pass. */
    private fun advance(ms: Long) {
        var left = ms
        while (left > 0) {
            val dt = minOf(left, 50L)
            drift += truth.driftWalk * sqrt(dt / 1000.0) * rnd.nextGaussian()
            pos += drift * dt / 1000.0
            clock += dt; left -= dt
            account(dt.toDouble(), onScreen())
        }
        if (clock >= end) throw Done()
    }

    private fun Random.nextGaussian(): Double {
        var u: Double; var v: Double; var s: Double
        do { u = nextDouble(-1.0, 1.0); v = nextDouble(-1.0, 1.0); s = u * u + v * v } while (s >= 1 || s == 0.0)
        return u * sqrt(-2 * kotlin.math.ln(s) / s)
    }

    /** The camera: a shift lands at the next round, batch by batch. */
    private fun cameraShift(us: Double) {
        val (n, perFrameNs) = SyncEngine.burstPlan(us, if (belief.shortenUs > 0) belief.shortenUs else SyncEngine.SHORTEN_US) ?: return
        shifts++
        if (us > belief.periodUs / 2) longWayShifts++
        val sinceRound = (clock + roundPhase) % truth.roundMs
        advance(truth.roundMs - sinceRound)
        var perFrameUs = perFrameNs / 1000.0
        if (perFrameUs > truth.maxExtendUsPerFrame) perFrameUs = truth.maxExtendUsPerFrame
        if (perFrameUs < -truth.shortenCapUs) perFrameUs = -truth.shortenCapUs
        repeat(n) {
            pos += truth.gs * 2 * perFrameUs
            // The batch's frames show the line where it now is.
            clock += truth.batchMs.toLong()
            account(truth.batchMs, onScreen())
        }
        advance(60) // capture results come back
    }

    private fun gauss() = rnd.nextGaussian()

    private fun seenLines(): List<Double> {
        val out = ArrayList<Double>()
        for (s in truth.statics) if (s.toInt() in truth.region) out += s + 0.3 * gauss()
        for (f in truth.falseFeatures) {
            val x = f.centre + f.wander * kotlin.math.sin(2 * Math.PI * clock / 1000.0 / f.periodS)
            val passes = !belief.shapeCheck || f.fullWidth || rnd.nextDouble() < truth.shapeLeak
            if (rnd.nextDouble() < f.showRate && x.toInt() in truth.region && passes) out += x + gauss()
        }
        val p = truePos()
        val miss = truth.missRate + if (belief.shapeCheck) truth.shapeMiss else 0.0
        if (onScreen(p) && p.toInt() in truth.region && rnd.nextDouble() > miss) out += p + truth.sightNoisePx * gauss()
        return out
    }

    val io = object : HoldIo {
        override fun now() = clock
        override suspend fun sleep(ms: Long) = advance(ms)
        override suspend fun shift(us: Double) = cameraShift(us)
        override suspend fun look(ms: Long): Pair<List<Double>, Boolean> {
            val startPos = truePos()
            advance(ms)
            val isPlain = plain(clock)
            // A line that moved a lot during the look doesn't cluster into a steady line.
            if (!isPlain || abs(truePos() - startPos) > 6) return emptyList<Double>() to !isPlain
            return seenLines() to false
        }
        override suspend fun probe(us: Double, expectedPx: Double): Double {
            advance(300)
            cameraShift(us)
            advance(150)
            advance(300)
            val p = truePos()
            return when {
                onScreen(p) && p.toInt() in truth.region && rnd.nextDouble() > 0.2 -> p + 2 * gauss()
                rnd.nextDouble() < truth.probeFalseRate -> truth.region.first + rnd.nextDouble() * (truth.region.last - truth.region.first)
                else -> Double.NaN
            }
        }
        override fun takeManualUs() = 0.0
        override fun say(msg: String) { log += "%7.2f  %s".format(clock / 1000.0, msg) }
        override fun bandVisible(visible: Boolean) {}
    }

    /** Wrap [io] so every shift is sent as separate nudges of at most [chunkUs] (the 0.8.1 mistake). */
    fun chunkedIo(chunkUs: Double) = object : HoldIo by io {
        override suspend fun shift(us: Double) {
            var left = us
            while (left > 1.0) { val s = minOf(left, chunkUs); io.shift(s); left -= s }
        }
    }

    data class Result(val name: String, val seconds: Double, val visiblePct: Double, val episodes: Int, val longestS: Double, val shifts: Int, val longWay: Int) {
        override fun toString() = "%-34s %5.0f s  visible %5.2f%%  episodes %3d  longest %4.1f s  shifts %3d (long way %d)".format(name, seconds, visiblePct, episodes, longestS, shifts, longWay)
    }

    /** Run the app's hold for [seconds] of virtual time. */
    fun run(name: String, seconds: Double, ioOverride: HoldIo? = null, printLog: Boolean = false): Result {
        end = (seconds * 1000).toLong()
        val marks = StaticMarks().apply { screen = belief.screen; belief.staticMarks.forEach { add(it, 0) } }
        val beliefCycle = abs(belief.gs) * belief.periodUs
        val hidden = beliefCycle - (belief.screen.last - belief.screen.first)
        val pt = PhaseTracker(beliefCycle, belief.screen.first.toDouble(), belief.screen.last.toDouble(),
            belief.screen.last + hidden / 2, belief.drift, belief.driftSigma)
        val h = Holder(ioOverride ?: io, marks, belief.screen, belief.gs, belief.periodUs, belief.shortenUs, belief.needSteady, belief.probeEveryMs)
        try { runBlocking { h.hold(pt) } } catch (_: Done) {}
        if (printLog) log.forEach(::println)
        return Result(name, seconds, 100 * visibleMs / (seconds * 1000), episodes, longestEpisodeMs / 1000, shifts, longWayShifts)
    }

}
