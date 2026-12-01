package io.github.davidleemartins.beamlock.sync

import kotlin.math.abs

/**
 * What the hold needs from the camera and the picture. [SyncEngine] implements it with
 * the real camera; HoldSim (tests) implements it with a simulated CRT and camera, so the
 * same hold code runs in both.
 */
interface HoldIo {
    /** Milliseconds, monotonic. */
    fun now(): Long
    suspend fun sleep(ms: Long)
    /**
     * Shift the band's phase by [us] in one burst (negative shortens frames) and return once
     * it has landed. On the real camera that can take up to a round of the repeating burst.
     */
    suspend fun shift(us: Double)
    /** Lines seen over [ms], static features included, and whether the picture was mostly too busy to tell. */
    suspend fun look(ms: Long): Pair<List<Double>, Boolean>
    /** Shift by [us] and find what moved by about [expectedPx] (BandMotion.locateByNudge); NaN if nothing. */
    suspend fun probe(us: Double, expectedPx: Double): Double
    /** A pending manual move (µs), cleared by reading it. */
    fun takeManualUs(): Double
    fun say(msg: String)
    fun bandVisible(visible: Boolean)
}

/** Positions of features that don't move when nudged (screen edge, bezel glare). */
class StaticMarks {
    private val xs = ArrayList<Double>()
    private val at = ArrayList<Long>()
    var screen: IntRange? = null
    /**
     * Let edge marks follow a wandering feature. Only while holding: during calibration the
     * sliver is moved on purpose and often starts near an edge, and 0.8.5/0.8.6 (which always
     * followed) failed to lock at all, a mark next to the sliver swallowing it.
     */
    var follow = false

    fun clear() { xs.clear(); at.clear(); follow = false }
    fun add(x: Double, now: Long) { xs += x; at += now }
    val positions: List<Double> get() = xs

    fun nearEdge(x: Double): Boolean {
        val scr = screen ?: return false
        val edge = (scr.last - scr.first) * 0.12
        return x < scr.first + edge || x > scr.last - edge
    }

    /**
     * Edge features stay ignored; one in the middle of the screen is only ignored for
     * 30 s, so a mistake can't hide the real sliver for the rest of a recording.
     *
     * Edge features wander: in the 0.8.4 test one near the bottom edge was seen at 78, 88,
     * 92, 95 and 105 px as focus changed the framing, slipped past ±9 px marks and was taken
     * for the sliver again and again. So an edge mark follows the feature when it's seen
     * within ±[EDGE_TOL] px. (Marking the whole range it wandered over was tried: in
     * HoldSim it hid the real line passing through that strip for tens of seconds.)
     */
    fun isStatic(x: Double, now: Long): Boolean {
        if (screen == null) return xs.any { abs(it - x) <= 9 }
        for (i in xs.indices) {
            if (follow && nearEdge(xs[i]) && abs(xs[i] - x) <= EDGE_TOL) { xs[i] = 0.7 * xs[i] + 0.3 * x; return true }
            if (!follow && nearEdge(xs[i]) && abs(xs[i] - x) <= 9) return true
            if (abs(xs[i] - x) <= 9 && now - at[i] < 30_000) return true
        }
        return false
    }

    /** A line near the screen's edge, close to a known edge feature: probably that feature. */
    fun looksLikeEdgeFeature(x: Double): Boolean = nearEdge(x) && xs.any { nearEdge(it) && abs(it - x) <= EDGE_TOL + 8 }

    companion object { const val EDGE_TOL = 12.0 }
}

/**
 * Keeping the sliver hidden, and the small moves that needs. Pure Kotlin: runs against
 * the real camera through [HoldIo] in the app, and against HoldSim in tests.
 */
class Holder(
    private val io: HoldIo,
    private val marks: StaticMarks,
    private val screen: IntRange,
    /** px per µs at the sync exposure. */
    var gs: Double,
    /** The CRT's period as the camera sees it, µs: a whole period moves the sliver a whole cycle. */
    private val periodUs: Double,
    /** How much a frame can be shortened, µs, as measured during calibration; 0 = not at all. */
    private val shortenUs: Double,
    /** Act only on lines seen in two looks in a row. */
    private val needSteady: Boolean = true,
    /**
     * Probe busy pictures this often (nudge the line and look for what moved). Off by default:
     * in every TV log the probes found look-alikes, not the sliver ("didn't confirm" every
     * 8 s in the 0.8.10 test), and each one moved the line 50 px that then had to be
     * corrected, often the long way round, past the screen.
     */
    private val probeEveryMs: Long = Long.MAX_VALUE,
) {
    private val canShorten = shortenUs > 0
    private val maxShortenUs = SyncEngine.MAX_BATCHES * 2 * shortenUs
    private var lastVerify = 0L
    private var lastSeen: List<Double> = emptyList()


    private fun static(x: Double) = marks.isStatic(x, io.now())

    /** Phase shift (µs) that moves the sliver by [movePx]: the short way if possible, else lengthen the long way round. */
    fun shiftFor(movePx: Double): Double {
        val direct = movePx / gs
        if (direct >= 0) return direct
        if (canShorten && -direct <= maxShortenUs) return direct
        return PhaseTracker.floorMod(direct, periodUs)
    }

    /**
     * Check that the line at [x] is really the sliver: a small nudge (about 15 px) must move
     * it. Edges and glare stay put; those are marked static. Returns the sliver's new
     * position, or null if it wasn't the sliver (or a check ran in the last 3 s).
     */
    suspend fun verify(x: Double, force: Boolean = false, driftPxPerS: Double = 0.0): Double? {
        if (marks.looksLikeEdgeFeature(x)) return null
        // Each test nudge shifts the sliver a little; don't let repeated checks add up.
        if (!force && io.now() - lastVerify < 3000) return null
        lastVerify = io.now()
        val smallUs = smallUs()
        val t0 = io.now()
        io.shift(smallUs)
        io.sleep(200)
        val after = io.look(400).first
        val dt = (io.now() - t0) / 1000.0
        if (after.any { abs(it - x) <= 3 }) {
            marks.add(x, io.now())
            // Undo the test nudge.
            io.shift(if (canShorten) -smallUs else periodUs - smallUs)
            io.say("static feature at %.1f (didn't move with a %.0f us test nudge); ignoring it".format(x, smallUs))
            return null
        }
        // Only a line found where the nudge should have taken it counts. (It used to fall back
        // to the expected place when nothing was found, so a feature that came and went got
        // "confirmed" as the sliver: 0.8.4 test, 106.7 s.)
        // The test nudge waits for a burst round, so allow for the drift meanwhile.
        val expected = x + gs * smallUs + driftPxPerS * dt
        val moved = after.filterNot { static(it) }.minByOrNull { abs(it - expected) }
        if (moved == null || abs(moved - expected) > 10) {
            // Not the sliver as far as we can tell; put back the test nudge's effect on the real one.
            io.shift(if (canShorten) -smallUs else periodUs - smallUs)
            io.say("check at %.1f inconclusive (nothing moved there); ignoring it".format(x))
            return null
        }
        return moved
    }

    fun smallUs() = (15.0 / abs(gs)).coerceIn(150.0, 2000.0)

    private suspend fun probe(pt: PhaseTracker): Double {
        val us = (25.0 / abs(gs)).coerceIn(150.0, 2000.0)
        val found = io.probe(us, gs * us)
        pt.moved(gs * us)
        return found
    }

    private fun scanStep(pt: PhaseTracker, last: LongArray) {
        pt.predict((io.now() - last[0]) / 1000.0); last[0] = io.now()
    }

    /**
     * Keep the sliver hidden until cancelled. [pt] predicts where the sliver is from the
     * known drift and every nudge; sightings on plain pictures correct the position and,
     * over time, the drift. Corrections are planned from the prediction, so they also
     * happen over busy game graphics where the line can't be seen.
     */
    suspend fun hold(pt: PhaseTracker) {
        marks.follow = true
        val last = longArrayOf(io.now())
        var lastLog = io.now()
        var lastInfo = io.now()
        while (true) {
            scanStep(pt, last)
            val manual = io.takeManualUs()
            if (manual != 0.0) {
                val s = if (manual < 0 && canShorten && -manual <= maxShortenUs) manual else PhaseTracker.floorMod(manual, periodUs)
                io.shift(s)
                pt.moved(gs * manual)
            }
            val (raw, busy) = io.look(400)
            val seen = raw.filterNot { static(it) }
            scanStep(pt, last)
            io.bandVisible(seen.isNotEmpty())
            if (busy && probeEveryMs < Long.MAX_VALUE && io.now() - lastInfo > probeEveryMs) {
                // Busy picture: no direct view of the line. Every few seconds, nudge it slightly
                // and look for what moved, so the tracker isn't flying blind.
                lastInfo = io.now()
                val found = probe(pt)
                val foundAt = io.now()
                scanStep(pt, last)
                if (found.isFinite()) {
                    // A changing game picture can fake the pair of changes; only believe a probe
                    // that a second probe confirms: the sliver must move the same ~25 px again,
                    // plus whatever it drifted in between (each probe waits for a burst round,
                    // so that's a few seconds; HoldSim showed a fixed ±6 px rejecting real hits).
                    // A probe can miss a real sliver (busy frames); allow one more try.
                    val step = gs * (25.0 / abs(gs)).coerceIn(150.0, 2000.0)
                    var again = Double.NaN; var expect = Double.NaN; var tol = 0.0
                    for (k in 1..2) {
                        again = probe(pt)
                        scanStep(pt, last)
                        val dt = (io.now() - foundAt) / 1000.0
                        expect = found + k * step + pt.drift * dt
                        tol = 8 + 3 * pt.driftSigma * dt
                        if (again.isFinite()) break
                    }
                    if (again.isFinite() && abs(again - expect) <= tol) {
                        val innov = pt.sighted(again)
                        io.say("hold: probe found the sliver at %.1f over a busy picture, confirmed (innovation %+.1f px)".format(again, innov))
                    } else io.say("hold: probe saw something at %.1f but a second probe didn't confirm it (saw %.1f, expected %.1f ±%.0f); ignoring".format(found, again, expect, tol))
                } else io.say("hold: probe found no sliver (hidden); predicted %.1f".format(pt.pos))
            }
            if (busy) lastSeen = emptyList()
            if (!busy) {
                lastInfo = io.now()
                // The sliver stays put from one look to the next; a flicker of glare or a picture
                // detail usually doesn't. Act only on a line seen in two looks in a row (HoldSim:
                // a look-alike that got through now and then was taken as a sighting and taught
                // the tracker a false drift).
                val steady = if (!needSteady) seen else seen.filter { x -> lastSeen.any { abs(it - x) <= 5 } }
                lastSeen = seen
                if (seen.isEmpty()) pt.notSeen()
                else if (steady.isNotEmpty()) {
                    // Nearest line to where we expect the sliver; far from the prediction, check it moves first.
                    val cand = steady.minBy { abs(pt.delta(pt.pos, it)) }
                    // Take it as a sighting straight away only if it's close to the prediction and not
                    // in an edge strip with known features; otherwise check that it moves first.
                    // (0.8.4: with ±60 px uncertainty, a glare line 135 px off was accepted unchecked.)
                    val near = abs(pt.delta(pt.pos, cand)) <= 30 + 3 * pt.posSigma
                    if (near && !marks.looksLikeEdgeFeature(cand)) {
                        val innov = pt.sighted(cand)
                        io.say("hold: seen at %.1f (innovation %+.1f px), drift now %+.2f ±%.2f".format(cand, innov, pt.drift, pt.driftSigma))
                    } else {
                        val moved = verify(cand, force = true, driftPxPerS = pt.drift)
                        scanStep(pt, last)
                        if (moved != null) {
                            pt.moved(gs * smallUs())
                            val innov = pt.sighted(moved)
                            io.say("hold: confirmed sliver at %.1f (innovation %+.1f px), drift now %+.2f ±%.2f".format(moved, innov, pt.drift, pt.driftSigma))
                        }
                    }
                }
            }
            val c = pt.correctionPx()
            if (c != 0.0) {
                val s = shiftFor(c)
                io.say("hold: predicted at %.1f, moving %+.1f px (nudge %.0f us)".format(pt.pos, c, s))
                io.shift(s)
                pt.moved(c, relSigma = 0.1)
            }
            if (io.now() - lastLog > 30_000) {
                lastLog = io.now()
                io.say("hold: predicted %.1f ±%.1f px, drift %+.2f ±%.2f px/s, %d sightings".format(pt.pos, pt.posSigma, pt.drift, pt.driftSigma, pt.sightings))
            }
            io.sleep(150)
        }
    }
}
