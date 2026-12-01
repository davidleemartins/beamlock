package io.github.davidleemartins.beamlock.sync

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Situations no TV test has covered yet, run through the app's [Holder] in [HoldSim].
 * Thresholds sit a little above what the current code achieves, so a change that makes
 * any of them worse fails here before it reaches the phone.
 */
class HoldScenariosTest {
    private val screen = 67..383
    private val period = 16648.3

    private fun sim(seed: Int, gsTrue: Double = -0.0355, driftTrue: Double = 0.4, driftBelief: Double = 0.0,
                    picture: List<Pair<Double, Boolean>>, loop: Double, shorten: Boolean = true,
                    capUs: Double = Double.POSITIVE_INFINITY): HoldSim {
        val gsBelief = -0.0362
        val cycle = kotlin.math.abs(gsBelief) * period
        return HoldSim(
            HoldSim.Truth(gs = gsTrue, periodUs = period, startPos = screen.last + (cycle - (screen.last - screen.first)) / 2,
                drift = driftTrue, screen = screen, region = 71..379, picture = picture, pictureLoopS = loop,
                shortenCapUs = if (shorten) 1000.0 else 0.0, maxExtendUsPerFrame = capUs),
            HoldSim.Belief(gs = gsBelief, periodUs = period, screen = screen, drift = driftBelief,
                driftSigma = SyncEngine.SYNC_DRIFT_SIGMA, shortenUs = if (shorten) 200.0 else 0.0),
            seed)
    }

    private fun avg(name: String, make: (Int) -> HoldSim): HoldSim.Result {
        val rs = (1..8).map { make(it).run(name, 600.0) }
        val r = HoldSim.Result(name, 600.0, rs.map { it.visiblePct }.average(), rs.sumOf { it.episodes } / 8,
            rs.maxOf { it.longestS }, rs.sumOf { it.shifts } / 8, rs.sumOf { it.longWay } / 8)
        println(r)
        return r
    }

    /** Mostly game graphics: 6 s of plain picture a minute. */
    @Test fun mostlyGame() {
        val r = avg("mostly game, drift off 0.4 px/s") { sim(it, picture = listOf(0.0 to true, 6.0 to false), loop = 60.0) }
        assertTrue("$r", r.visiblePct < 3.0)
    }

    /**
     * Game graphics the whole time after a short plain start. The hold is blind here and
     * keeps the line hidden only as long as its drift estimate stays right; probes were
     * turned off because on the TV they found look-alikes, not the sliver. This is the
     * open problem (docs/PLAN.md): how stable the drift really is hasn't been measured,
     * and the simulator's drift wander is a pessimistic guess.
     */
    @Test fun allGame() {
        val r = avg("all game after 10 s, drift off 0.4") { sim(it, picture = listOf(0.0 to true, 10.0 to false), loop = Double.POSITIVE_INFINITY) }
        assertTrue("$r", r.visiblePct < 30.0)
    }

    /** Shortening doesn't work on this phone: every backwards move goes the long way. */
    @Test fun noShortening() {
        val r = avg("no shortening, mostly game") { sim(it, shorten = false, picture = listOf(0.0 to true, 6.0 to false), loop = 60.0) }
        assertTrue("$r", r.visiblePct < 3.5)
    }

    /**
     * A camera that caps how much longer a frame can be. The 0.8.2 clip showed +2 ms per
     * frame applied in full (each 4 ms nudge moved the line ~145 px = gs x 4000 µs), and
     * bursts never ask for more than that, so a cap at 2 ms must change nothing.
     */
    @Test fun capAtTwoMsIsFine() {
        val capped = avg("frames capped at +2 ms, no shortening") { sim(it, shorten = false, capUs = 2000.0, picture = listOf(0.0 to true, 6.0 to false), loop = 60.0) }
        assertTrue("$capped", capped.visiblePct < 3.5)
        // For the record: a 1 ms cap would break long-way moves (about 30% visible). If the
        // Camera check ever shows one, bursts need more, smaller batches.
        avg("frames capped at +1 ms, no shortening") { sim(it, shorten = false, capUs = 1000.0, picture = listOf(0.0 to true, 6.0 to false), loop = 60.0) }
    }
}
