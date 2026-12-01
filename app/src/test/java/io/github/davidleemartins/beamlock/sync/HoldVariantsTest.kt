package io.github.davidleemartins.beamlock.sync
import org.junit.Test
/** Compares hold options over many seeds and prints the table (no pass mark): the numbers behind the choices in Holder. */
class HoldVariantsTest {
    private fun avg(name: String, n: Int = 32, secs: Double = 300.0, make: (Int) -> HoldSim) {
        val rs = (1..n).map { make(it).run(name, secs) }
        println("%-58s visible %5.2f%%  longest %5.1f s  shifts %3d  long way %2d".format(name, rs.map { it.visiblePct }.average(), rs.map { it.longestS }.average(), rs.sumOf { it.shifts } / n, rs.sumOf { it.longWay } / n))
    }
    private fun scen(seed: Int, probe: Long, falseRate: Double, cap: Double, use: Double, drift: Double, beliefDrift: Double,
                     picture: List<Pair<Double, Boolean>>, loop: Double, feature: Boolean = false): HoldSim {
        val screen = 35..426; val period = 16648.6; val g = -0.03289
        val cycle = -g * period
        return HoldSim(
            HoldSim.Truth(gs = g, periodUs = period, startPos = screen.last + (cycle - (screen.last - screen.first)) / 2, drift = drift,
                screen = screen, region = 39..422, shortenCapUs = cap, probeFalseRate = falseRate,
                falseFeatures = if (feature) listOf(HoldSim.FalseFeature(60.0, 10.0)) else emptyList(),
                picture = picture, pictureLoopS = loop),
            HoldSim.Belief(gs = g, periodUs = period, screen = screen, drift = beliefDrift, driftSigma = 0.6, shortenUs = use, shapeCheck = true, probeEveryMs = probe),
            seed)
    }
    @Test fun compare() {
        val allGame = listOf(0.0 to true, 10.0 to false)
        val mostlyGame = listOf(0.0 to true, 6.0 to false)
        for (err in listOf(0.4, 0.1))
            for ((pname, probe) in listOf("probes off" to Long.MAX_VALUE, "probes 20 s" to 20_000L)) {
                avg("all game, drift off $err, $pname, real false rate", secs = 600.0) { scen(it, probe, 0.8, 80.0, 64.0, err, 0.0, allGame, Double.POSITIVE_INFINITY) }
                avg("mostly game, drift off $err, $pname, real false rate", secs = 600.0) { scen(it, probe, 0.8, 80.0, 64.0, err, 0.0, mostlyGame, 60.0) }
            }
    }
}
