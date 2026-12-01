package io.github.davidleemartins.beamlock.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Real TV tests turned into regression scenarios. Each log in test/resources/logs is what
 * the app said on David's Fairphone 6 against the Toshiba CRT (MiSTer NES core, 240p Test
 * Suite). What the hold believed comes from the log; what was really true comes from the
 * recorded clip (where the line showed, and when), as noted on each scenario. The app's own
 * [Holder] then runs against [HoldSim] with those numbers, for several random seeds.
 */
class RealTestsTest {

    /** What a log says about the hold. */
    data class LogFacts(val holdAtS: Double, val recordAtS: Double, val cyclePx: Double, val screen: IntRange,
                        val drift: Double, val driftSigma: Double, val gs: Double, val statics: List<Double>, val periodUs: Double)

    private fun parse(name: String): LogFacts {
        val text = javaClass.classLoader!!.getResource("logs/$name")!!.readText()
        val hold = Regex("""(\d+\.\d+)\s+hold: tracker cycle (\d+) px, screen (\d+)\.\.(\d+), drift ([-+]\d+\.\d+) ±(\d+\.\d+) px/s, gs (-?\d+\.\d+)""").find(text)!!.groupValues
        val record = Regex("""(\d+\.\d+)\s+record: period (\d+\.\d+) ns""").find(text)!!.groupValues
        val holdAt = hold[1].toDouble()
        val statics = Regex("""(\d+\.\d+)\s+static feature at (\d+\.\d+)""").findAll(text)
            .filter { it.groupValues[1].toDouble() <= holdAt }.map { it.groupValues[2].toDouble() }.toList()
        return LogFacts(holdAt, record[1].toDouble(), hold[2].toDouble(), hold[3].toInt()..hold[4].toInt(),
            hold[5].toDouble(), hold[6].toDouble(), hold[7].toDouble(), statics, record[2].toDouble() / 1000)
    }

    private fun runSeeds(name: String, seeds: Int = 24, seconds: Double = 300.0, make: (Int) -> HoldSim, chunked: Boolean = false): HoldSim.Result {
        val rs = (1..seeds).map { seed -> make(seed).let { s -> s.run(name, seconds, if (chunked) s.chunkedIo(4000.0) else null) } }
        val r = HoldSim.Result(name, seconds, rs.map { it.visiblePct }.average(), rs.sumOf { it.episodes } / seeds,
            rs.maxOf { it.longestS }, rs.sumOf { it.shifts } / seeds, rs.sumOf { it.longWay } / seeds)
        println(r)
        return r
    }

    @Test fun logsParse() {
        val f = parse("0.8.2-white-lock.txt")
        assertEquals(603.0, f.cyclePx, 0.1)
        assertEquals(67..383, f.screen)
        assertEquals(-0.03621, f.gs, 1e-6)
        assertEquals(listOf(79.2), f.statics)
        val g = parse("0.8.1-game-lock.txt")
        assertEquals(263..399, g.screen)
        assertEquals(listOf(271.6, 359.4, 385.1), g.statics)
    }

    /**
     * 0.8.2, locked on white. From the clip: no line for the first ~45 s of recording, then
     * the line came in at the screen's edge. It was hidden at the centre of the hidden zone
     * (526) and reached the edge (~383) ~48 s later with no corrections in between, so the
     * real drift was about -3 px/s, not the -1.01 the 8 s measurement gave (the half-exposure
     * estimate at mix 31 had said -3.6). Picture, from hold start: white to 60 s, menu (plain)
     * to 68, maze (busy) to 82, menu to 86, Hill zone (busy) to 98, menu to 104, repeating.
     */
    private fun white082(seed: Int, shortenWorks: Boolean = true, canShorten: Boolean = true, chunked: Boolean = false, region: IntRange = 71..379, glare: List<Double> = emptyList()): HoldSim {
        val f = parse("0.8.2-white-lock.txt")
        val hiddenCentre = f.screen.last + (f.cyclePx - (f.screen.last - f.screen.first)) / 2
        return HoldSim(
            HoldSim.Truth(gs = -0.0355, periodUs = f.periodUs, startPos = hiddenCentre, drift = -3.0,
                screen = f.screen, region = region, statics = f.statics + glare,
                picture = listOf(0.0 to true, 68.0 to false, 82.0 to true, 86.0 to false, 98.0 to true), pictureLoopS = 104.0,
                shortenCapUs = if (shortenWorks) 1000.0 else 0.0),
            HoldSim.Belief(gs = f.gs, periodUs = f.periodUs, screen = f.screen, drift = f.drift,
                driftSigma = maxOf(f.driftSigma, SyncEngine.SYNC_DRIFT_SIGMA), shortenUs = if (canShorten) 200.0 else 0.0, staticMarks = f.statics),
            seed)
    }

    @Test fun white082Holds() {
        val now = runSeeds("0.8.2 white, shortening works", make = { white082(it) })
        val inset = runSeeds("0.8.2 white, 0.8.3 (inset 12 px)", make = { white082(it, region = 79..371) })
        val glare = runSeeds("0.8.2 white, glare lines at the edges", make = { white082(it, glare = listOf(72.0, 377.0)) })
        assertTrue("looking near the edge must help: $now vs $inset", now.visiblePct < inset.visiblePct)
        // Glare right at the edge hides a line passing through it (they look the same): about
        // what the 12 px inset cost, or a bit more. Known limit, see docs/TESTING.md.
        assertTrue("edge glare: $glare vs $inset", glare.visiblePct < inset.visiblePct * 1.6)
        val noShort = runSeeds("0.8.2 white, no shortening", make = { white082(it, shortenWorks = false, canShorten = false) })
        // The 0.8.1/0.8.2 way: big shifts as separate 4 ms nudges, each waiting a round.
        val old = runSeeds("0.8.2 white, 0.8.1-style chunks", make = { white082(it, shortenWorks = false, canShorten = false) }, chunked = true)
        assertTrue("chunked nudges should walk the line: $old", old.longestS >= 3.5)
        assertTrue("one-burst shifts must beat chunks: $noShort vs $old", noShort.visiblePct < old.visiblePct)
        assertTrue("shortening should help: $now vs $noShort", now.visiblePct <= noShort.visiblePct + 0.2)
        assertTrue("hold on the 0.8.2 numbers: $now", now.visiblePct < 3.0)
    }

    /**
     * 0.8.4, locked on white. The clip shows a line-like feature near the bottom edge of
     * the screen that the log saw at 78-105 px as focus changed the framing; it was taken
     * for the sliver (one "confirmed" check found nothing and fell back to the expected
     * place) and the corrections it caused moved the real line into view, e.g. on white at
     * ~160-167 s. The step-measured gs (-0.02975) was 14% below g (-0.03469), so the band
     * cycle was 495 px instead of 577. Now gs = g. Real drift unknown (the +4.4 the hold
     * ended up with came from false sightings); taken as +1.5. Shortening didn't work.
     * Picture from hold start: white to 46 s, menu to 50, maze (busy) to 58, menu to 60,
     * Hill zone (busy) to 72, menu to 76, white after.
     */
    private fun white084(seed: Int, beliefGs: Double = -0.03469, feature: Boolean = true, roundMs: Long = 2000, shape: Boolean = false): HoldSim {
        val f = parse("0.8.4-white-lock.txt")
        val gTrue = -0.03469
        val trueCycle = -gTrue * f.periodUs
        val hiddenCentre = f.screen.last + (trueCycle - (f.screen.last - f.screen.first)) / 2
        return HoldSim(
            HoldSim.Truth(gs = gTrue, periodUs = f.periodUs, startPos = hiddenCentre, drift = 1.5,
                screen = f.screen, region = (f.screen.first + 4)..(f.screen.last - 4), shortenCapUs = 0.0, roundMs = roundMs,
                falseFeatures = if (feature) listOf(HoldSim.FalseFeature(centre = 92.0, wander = 13.0)) else emptyList(),
                picture = listOf(0.0 to true, 50.0 to false, 58.0 to true, 60.0 to false, 72.0 to true), pictureLoopS = 120.0),
            HoldSim.Belief(gs = beliefGs, periodUs = f.periodUs, screen = f.screen, drift = f.drift, driftSigma = f.driftSigma,
                shortenUs = 0.0, shapeCheck = shape),
            seed)
    }

    @Test fun white084Holds() {
        // As the app runs now: gs = g, shape check on, lines must show in two looks in a row.
        val now = runSeeds("0.8.4 white, now", make = { white084(it, shape = true) })
        val steps = runSeeds("0.8.4 white, gs from steps", make = { white084(it, beliefGs = -0.02975, shape = true) })
        val noShape = runSeeds("0.8.4 white, no shape check", make = { white084(it) })
        val clean = runSeeds("0.8.4 white, no look-alike", make = { white084(it, feature = false, shape = true) })
        runSeeds("0.8.4 white, 20-batch mix (0.67 s rounds)", make = { white084(it, roundMs = 667, shape = true) })
        // The shape check assumes it works as modelled: 10% of look-alike sightings still get
        // through, 5% of real ones are lost. Real numbers come from the next TV test's log. It
        // only helps together with acting on lines seen in two looks in a row: the occasional
        // look-alike that slips through is then ignored instead of taken as a sighting.
        assertTrue("shape check must help: $now vs $noShape", now.visiblePct < noShape.visiblePct)
        // gs = g is there because the readout speed doesn't depend on exposure and g is the
        // steadier measurement; in the simulator it changes little either way.
        assertTrue("$now vs $steps", now.visiblePct < steps.visiblePct + 1.0)
        assertTrue("without the look-alike: $clean", clean.visiblePct < 2.5)
        assertTrue("with the look-alike: $now", now.visiblePct < 4.0)
    }

    /**
     * 0.8.1, locked on game graphics: the screen was found as only 263..399 and the
     * sensitivity was never measured (0 steps). Kept to show why 0.8.2 refuses such a lock:
     * the true screen was far bigger, so the "hidden" zone was on screen.
     */
    @Test fun gameLock081WasBad() {
        val f = parse("0.8.1-game-lock.txt")
        val r = runSeeds("0.8.1 game lock (now refused)", seeds = 4, make = { seed ->
            HoldSim(
                HoldSim.Truth(gs = -0.029, periodUs = f.periodUs, startPos = 120.0, drift = 0.3,
                    screen = 70..440, region = 80..430, statics = f.statics,
                    picture = listOf(0.0 to false, 70.0 to true), pictureLoopS = 100.0),
                HoldSim.Belief(gs = f.gs, periodUs = f.periodUs, screen = f.screen, drift = f.drift, driftSigma = f.driftSigma,
                    shortenUs = 0.0, staticMarks = f.statics),
                seed)
        })
        assertTrue("a lock like this can't hold: $r", r.visiblePct > 10)
    }
}
