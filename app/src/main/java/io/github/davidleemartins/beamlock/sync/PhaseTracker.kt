package io.github.davidleemartins.beamlock.sync

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Keeps track of where the leftover sliver is, all the time, instead of only reacting
 * when it's seen.
 *
 * Position is measured in preview pixels along the band's axis, on the band's cycle:
 * positions repeat every [cyclePx] (one CRT refresh of phase). The visible screen is
 * [screenStart]..[screenEnd]; the rest of the cycle is the hidden zone.
 *
 * State: position p (px) and drift v (px/s), with a 2x2 covariance, as a small
 * Kalman filter. Every nudge we send moves p by a known amount (gs x phase shift);
 * every sighting of the line measures p (the nearest copy modulo the cycle) and,
 * over time, corrects v. Corrections are then planned from the estimate, so the
 * hold keeps working over busy game graphics where the line can't be seen, and it
 * gets better the more it's seen on plain pictures.
 *
 * Pure Kotlin, no Android, so it can be tested in a simulator.
 */
class PhaseTracker(
    val cyclePx: Double,
    val screenStart: Double,
    val screenEnd: Double,
    initialPos: Double,
    initialDrift: Double,
    /** 1-sigma uncertainty of [initialDrift], px/s. */
    driftSigma: Double,
    /** How fast the true drift can wander, px/s per sqrt(s). */
    private val driftWalk: Double = 0.02,
    /** Measurement noise of a sighting, px. */
    private val sightingSigma: Double = 2.0,
) {
    var pos = wrap(initialPos); private set
    var drift = initialDrift; private set
    // Covariance [[ppp, ppv], [ppv, pvv]]
    private var ppp = 4.0
    private var ppv = 0.0
    private var pvv = driftSigma * driftSigma
    var sightings = 0; private set
    /** Sightings too far off to be believed as drift; the position was reset instead. */
    var reanchors = 0; private set

    val hiddenCentre: Double get() = wrap(screenEnd + (cyclePx - (screenEnd - screenStart)) / 2)
    val hiddenHalfWidth: Double get() = (cyclePx - (screenEnd - screenStart)) / 2
    val driftSigma: Double get() = sqrt(pvv)
    val posSigma: Double get() = sqrt(ppp)

    fun wrap(x: Double): Double { val r = x % cyclePx; return if (r < 0) r + cyclePx else r }

    /** Signed shortest distance from a to b on the cycle. */
    fun delta(a: Double, b: Double): Double {
        var d = (b - a) % cyclePx
        if (d > cyclePx / 2) d -= cyclePx
        if (d < -cyclePx / 2) d += cyclePx
        return d
    }

    /** Advance the estimate by [dt] seconds. */
    fun predict(dt: Double) {
        if (dt <= 0) return
        pos = wrap(pos + drift * dt)
        // P = F P F' + Q, F = [[1, dt], [0, 1]]
        val q = driftWalk * driftWalk * dt
        ppp += 2 * dt * ppv + dt * dt * pvv + q * dt * dt / 3
        ppv += dt * pvv + q * dt / 2
        pvv += q
    }

    /** We moved the sliver on purpose by [movePx] (gs x phase shift). [movePx] is uncertain by [relSigma]. */
    fun moved(movePx: Double, relSigma: Double = 0.1) {
        pos = wrap(pos + movePx)
        val s = movePx * relSigma
        ppp += s * s
    }

    /** True if the estimate says the sliver is on screen (or within [marginPx] of it). */
    fun predictedVisible(marginPx: Double = 0.0): Boolean =
        pos >= screenStart - marginPx && pos <= screenEnd + marginPx

    /** The line was seen at screen position [y]. Returns the innovation (px). */
    fun sighted(y: Double): Double {
        val innov = delta(pos, y)
        // A sighting far outside what the estimate allows means the position was wrong
        // (a move that didn't land as planned), not that the drift changed: the 0.8.1 test
        // turned one 278 px miss into a -10.8 px/s "drift" and then chased it for minutes.
        // Re-anchor the position and leave the drift alone.
        val gate = 6 * sqrt(ppp + sightingSigma * sightingSigma)
        if (abs(innov) > maxOf(gate, 80.0)) {
            pos = wrap(y)
            ppp = sightingSigma * sightingSigma
            ppv = 0.0
            // The miss may still have been partly drift: let the next sightings revise it quickly.
            pvv = maxOf(pvv, 0.5 * 0.5)
            sightings++
            reanchors++
            return innov
        }
        // Kalman update with H = [1, 0]
        val s = ppp + sightingSigma * sightingSigma
        val kp = ppp / s
        val kv = ppv / s
        pos = wrap(pos + kp * innov)
        drift += kv * innov
        val nppp = (1 - kp) * ppp
        val nppv = (1 - kp) * ppv
        val npvv = pvv - kv * ppv
        ppp = nppp; ppv = nppv; pvv = npvv
        sightings++
        return innov
    }

    /**
     * A plain-picture check found no line: the sliver is (very likely) in the hidden
     * zone. If the estimate disagrees, pull it to the nearest hidden edge, weakly.
     */
    fun notSeen() {
        if (!predictedVisible()) return
        val toEnd = delta(pos, screenEnd + 5)
        val toStart = delta(pos, screenStart - 5)
        val target = if (abs(toEnd) < abs(toStart)) screenEnd + 5 else screenStart - 5
        val innov = delta(pos, target)
        val s = ppp + 400.0 // weak: ±20 px
        val kp = ppp / s; val kv = ppv / s
        pos = wrap(pos + kp * innov); drift += kv * innov
        ppp *= (1 - kp); ppv *= (1 - kp)
    }

    /**
     * Signed movement (px, shortest way round) that would bring the sliver to the middle
     * of the hidden zone, or 0 if it's close enough already ([tolerance] is a fraction
     * of the hidden half-width). The caller turns it into a lengthening nudge.
     */
    fun correctionPx(tolerance: Double = 0.35): Double {
        val off = delta(pos, hiddenCentre)
        return if (abs(off) <= hiddenHalfWidth * tolerance) 0.0 else off
    }

    companion object {
        fun floorMod(x: Double, m: Double) = x - m * floor(x / m)

        /**
         * Lengthening phase shift (µs, 0..period) that moves the sliver by [movePx] modulo
         * the cycle, given [gsPxPerUs] (sign included). Frames can only be made longer, so
         * a backwards move goes the long way round.
         */
        fun shiftUsFor(movePx: Double, gsPxPerUs: Double, periodUs: Double): Double =
            floorMod(movePx / gsPxPerUs, periodUs)
    }
}
