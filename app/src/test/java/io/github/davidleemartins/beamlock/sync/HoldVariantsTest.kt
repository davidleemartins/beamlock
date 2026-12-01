package io.github.davidleemartins.beamlock.sync
import org.junit.Test
/** Compares hold options over many seeds and prints the table (no pass mark): the numbers behind the choices in Holder. */
class HoldVariantsTest {
    private fun avg(name: String, n: Int = 32, make: (Int) -> HoldSim) {
        val rs = (1..n).map { make(it).run(name, 300.0) }
        println("%-44s visible %5.2f%%  longest %4.1f s".format(name, rs.map { it.visiblePct }.average(), rs.map { it.longestS }.average()))
    }
    private fun scen(seed: Int, feature: Boolean, shape: Boolean, steady: Boolean, drift: Double = 1.5, picture: List<Pair<Double, Boolean>> = listOf(0.0 to true, 50.0 to false, 58.0 to true, 60.0 to false, 72.0 to true)): HoldSim {
        val screen = 70..393; val period = 16648.6; val g = -0.03469
        val cycle = -g * period
        return HoldSim(
            HoldSim.Truth(gs = g, periodUs = period, startPos = screen.last + (cycle - (screen.last - screen.first)) / 2, drift = drift,
                screen = screen, region = 74..389, shortenWorks = false,
                falseFeatures = if (feature) listOf(HoldSim.FalseFeature(92.0, 13.0)) else emptyList(),
                picture = picture, pictureLoopS = 120.0),
            HoldSim.Belief(gs = g, periodUs = period, screen = screen, drift = 0.74, driftSigma = 1.0, canShorten = false, shapeCheck = shape, needSteady = steady),
            seed)
    }
    @Test fun compare() {
        for (f in listOf(false, true)) for (sh in listOf(false, true)) for (st in listOf(false, true))
            avg("feature=$f shape=$sh steady=$st") { scen(it, f, sh, st) }
        avg("game-heavy steady=false") { scen(it, false, true, false, 0.4, listOf(0.0 to true, 6.0 to false)) }
        avg("game-heavy steady=true") { scen(it, false, true, true, 0.4, listOf(0.0 to true, 6.0 to false)) }
    }
}
