package io.github.davidleemartins.beamlock.sync

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/**
 * Simulates holding the sliver hidden for 10 minutes: a CRT whose phase drifts
 * (with a slowly wandering rate), a camera whose nudges move the sliver by an amount
 * we only know roughly, and a picture that's plain (line detectable) only part of the
 * time. Compares the old hold (constant feed-forward + re-hide when seen) with the
 * PhaseTracker hold. Numbers are printed so the trade-offs can be read in test logs.
 */
class HoldSimulatorTest {

    data class Scenario(
        val name: String,
        val plainFraction: Double,   // share of time the picture is plain enough to see the line
        val driftErr: Double,        // 1-sigma error of the starting drift estimate, px/s
        val gsErr: Double,           // 1-sigma relative error of the sensitivity estimate
        val driftWalk: Double = 0.02,
        val busyAfterSec: Double = 0.0, // picture is always plain before this (lock screen)
        val residualDrift: Double = 3.0, // 1-sigma drift left after the timing mix, px/s
    )

    data class Outcome(val visibleFrac: Double, val nudges: Int, val longestVisibleSec: Double)

    private val cycle = 600.0
    private val screen = 390.0
    private val periodUs = 16_639.0
    private val dt = 0.1

    private fun run(sc: Scenario, tracker: Boolean, seed: Int, minutes: Double = 10.0): Outcome {
        val rnd = Random(seed)
        fun gauss() = rnd.nextDouble().let { u -> val v = rnd.nextDouble(); kotlin.math.sqrt(-2 * kotlin.math.ln(u.coerceAtLeast(1e-12))) * kotlin.math.cos(2 * Math.PI * v) }
        val gTrue = -cycle / periodUs
        val gEst = gTrue * (1 + sc.gsErr * gauss())
        var vTrue = sc.residualDrift * gauss()
        val vEst0 = vTrue + sc.driftErr * gauss()
        val hiddenCentre = screen + (cycle - screen) / 2
        var p = hiddenCentre
        val pt = PhaseTracker(cycle, 0.0, screen, hiddenCentre, vEst0, sc.driftErr, sightingSigma = 2.0)
        var t = 0.0; var visible = 0.0; var nudges = 0; var run = 0.0; var longest = 0.0
        var lastCorr = 0.0; var lastCheck = 0.0; var plain = true; var nextSwitch = 0.0
        fun wrap(x: Double) = PhaseTracker.floorMod(x, cycle)
        fun nudge(shiftUs: Double) { p = wrap(p + gTrue * shiftUs); nudges++ }
        while (t < minutes * 60) {
            // picture changes between plain and busy every 5-20 s
            if (t >= nextSwitch) {
                plain = t < sc.busyAfterSec || rnd.nextDouble() < sc.plainFraction
                nextSwitch = t + 5 + rnd.nextDouble() * 15
            }
            vTrue += sc.driftWalk * kotlin.math.sqrt(dt) * gauss()
            p = wrap(p + vTrue * dt)
            val isVisible = p in 0.0..screen
            if (isVisible) { visible += dt; run += dt; longest = maxOf(longest, run) } else run = 0.0
            // checks every 0.4 s; the line is only detectable on a plain picture, away from the edges
            if (t - lastCheck >= 0.4) {
                lastCheck = t
                val detectable = plain && p in screen * 0.04..screen * 0.96 && rnd.nextDouble() < 0.9
                if (tracker) {
                    pt.predict(0.4)
                    if (detectable) pt.sighted(p + 1.5 * gauss()) else if (plain) pt.notSeen()
                    val c = pt.correctionPx()
                    if (c != 0.0) {
                        val s = PhaseTracker.shiftUsFor(c, gEst, periodUs)
                        nudge(s); pt.moved(c, relSigma = 0.25)
                    }
                } else {
                    if (detectable) nudge(PhaseTracker.shiftUsFor(hiddenCentre - p, gEst, periodUs))
                    if (t - lastCorr >= 5) {
                        val shift = -vEst0 * (t - lastCorr) / gEst
                        lastCorr = t
                        if (shift > 0) nudge(shift)
                    }
                }
            }
            t += dt
        }
        return Outcome(visible / t, nudges, longest)
    }

    private fun compare(sc: Scenario): Pair<Double, Double> {
        val seeds = 0 until 60
        val old = seeds.map { run(sc, false, it) }
        val new = seeds.map { run(sc, true, it) }
        fun pct(xs: List<Outcome>) = xs.map { it.visibleFrac }.average() * 100
        fun worst(xs: List<Outcome>) = xs.maxOf { it.longestVisibleSec }
        println("%-34s  old: %5.2f%% visible (worst run %5.1f s, %4.0f nudges)   tracker: %5.2f%% (worst %5.1f s, %4.0f nudges)".format(
            sc.name, pct(old), worst(old), old.map { it.nudges }.average(), pct(new), worst(new), new.map { it.nudges }.average()))
        return pct(old) to pct(new)
    }

    @Test fun trackerHoldsBetterThanFeedForward() {
        // driftWalk 0.002 px/s/sqrt(s) is roughly a few ppm of clock wander over minutes;
        // 0.02 is a pessimistic case (e.g. a console warming up).
        val w = 0.002
        val results = listOf(
            Scenario("white screen, 20-step mix", 1.0, 1.0, 0.25, w),
            Scenario("mostly game, 20-step mix", 0.2, 0.25, 0.25, w, 30.0),
            Scenario("game only, 20-step mix", 0.0, 0.25, 0.25, w, 30.0),
            Scenario("game only, 60-step mix", 0.0, 0.25, 0.25, w, 30.0, residualDrift = 0.4),
            Scenario("game only, 20-step + gs to 5%", 0.0, 0.1, 0.05, w, 30.0),
            Scenario("mostly game, 20-step + gs to 5%", 0.2, 0.1, 0.05, w, 30.0),
            Scenario("game only, 60-step + gs to 5%", 0.0, 0.1, 0.05, w, 30.0, residualDrift = 0.4),
            Scenario("mostly game, 60-step + gs to 5%", 0.2, 0.1, 0.05, w, 30.0, residualDrift = 0.4),
            Scenario("mostly game, wandering clocks", 0.2, 0.1, 0.05, 0.02, 30.0, residualDrift = 0.4),
        ).map { compare(it) }
        // The tracker should never be clearly worse, and should beat the old hold when the line is sometimes visible.
        results.forEach { (old, new) -> assertTrue("tracker $new% vs old $old%", new <= old + 0.5) }
        assertTrue(results[1].second < results[1].first)
        assertTrue("best case should hold", results[6].second < 5.0)
    }
}
