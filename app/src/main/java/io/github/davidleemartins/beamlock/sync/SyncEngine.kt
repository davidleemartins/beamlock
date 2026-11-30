package io.github.davidleemartins.beamlock.sync

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import io.github.davidleemartins.beamlock.camera.HsCamera
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class Phase { Searching, Starting, Brightness, FindingScreen, MeasuringDrift, MatchingTiming, Hiding, Locked, Failed }

data class SyncStatus(
    val phase: Phase = Phase.Starting,
    /** 0-1 through calibration. */
    val progress: Float = 0f,
    val hz: Double = 0.0,
    val driftPxPerSec: Double? = null,
    val mix: String? = null,
    val bandVisible: Boolean = false,
    val error: String? = null,
    /** The CRT's real refresh period by the phone's clock, once measured. */
    val periodNs: Double? = null,
    /** Advice for the user, e.g. to move back. */
    val hint: String? = null,
    /** While searching: how many sweeps in a row have seen a CRT (0 = none in view). */
    val crtSeen: Int = 0,
)

/**
 * Finds the CRT's timing with the band itself as the reference, then hides the
 * leftover sliver and keeps it hidden. The method crt-probe 0.10 proved:
 *
 *  1. Auto brightness at half-refresh exposure (sharp band edges).
 *  2. Sweep: run off-speed so the band crosses the screen; lit rows = the screen.
 *  3. Two-point: drift at f0 and f0 + 20 µs gives sensitivity g and the zero-drift
 *     frame duration f*.
 *  4. Mix two of the camera's frame-duration steps around f* in a 20-batch
 *     pattern, biased so the small remaining drift is the kind that LONGER frames
 *     correct (at the sync exposure the camera can't make frames shorter).
 *  5. Switch to the sync exposure (one refresh minus 300 µs): the picture becomes
 *     even except for a thin sliver. Nudge it into the part of the band's cycle
 *     that never shows on screen.
 *  6. Hold: correct the known drift every 5 s and re-hide if the sliver shows.
 */
class SyncEngine(
    private val camera: HsCamera,
    /** Grab the current preview (main thread). */
    private val grab: () -> Bitmap?,
    /** Diagnostic log (shared from Settings). */
    private val say: (String) -> Unit = {},
) {
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status

    private val log = "SyncEngine"
    private var t = 0.0           // refresh period, ns
    private var k = 1             // refreshes per camera frame
    private var axis = 0
    private var region: IntRange? = null      // where to look for lines (slightly inset)
    private var screen: IntRange? = null      // the whole lit screen
    private var gs = 0.0                      // px per µs at the sync exposure (measured on the sliver)
    private var g = 0.0           // px per µs of phase
    private var pattern: List<Long> = emptyList()
    private var exposure = 0L
    private var iso = 400
    private var awbLock = false
    private var holdDrift = 0.0
    private var mixA = 0.0; private var mixB = 0.0; private var mixFA = 0L; private var mixFB = 0L; private var mixCount = 0
    @Volatile private var pendingManualUs = 0.0
    private var focus: Float? = null

    class Failure(message: String) : Exception(message)

    private fun set(phase: Phase, progress: Float) = _status.update { it.copy(phase = phase, progress = progress) }

    /** Calibrate, hide, then hold until cancelled. */
    suspend fun run(hz: Double, halfRate: Boolean, waitForCrt: Boolean) {
        _status.value = SyncStatus(hz = hz, phase = if (waitForCrt) Phase.Searching else Phase.Starting)
        try {
            if (waitForCrt) search(hz, halfRate)
            calibrate(hz, halfRate)
            hold()
        } catch (e: Failure) {
            say("failed: ${e.message}")
            _status.update { it.copy(phase = Phase.Failed, error = e.message) }
        }
    }

    @Volatile private var skipSearch = false

    /**
     * Frame-duration offset that sweeps the band across about 60% of its cycle per
     * second, whatever the frame rate (at half rate each frame must step twice as far).
     */
    private fun sweepOffsetNs(): Long = (0.6 * t * (k * t / 1e9)).roundToLong()

    /** Stop waiting for a CRT and start locking now. */
    fun lockNow() { skipSearch = true }

    /** Sweep profiles (max and min per row/column over [ms]), both axes. */
    private suspend fun sweepProfiles(ms: Long): List<Pair<FloatArray, FloatArray>>? {
        var maxR: FloatArray? = null; var minR: FloatArray? = null
        var maxC: FloatArray? = null; var minC: FloatArray? = null
        fun upd(a: FloatArray?, p: FloatArray, hi: Boolean) =
            if (a == null) p.copyOf() else FloatArray(p.size) { if (hi) maxOf(a[it], p[it]) else minOf(a[it], p[it]) }
        frames(ms) { b ->
            val r = Profiles.profile(b, 0); val c = Profiles.profile(b, 1)
            maxR = upd(maxR, r, true); minR = upd(minR, r, false)
            maxC = upd(maxC, c, true); minC = upd(minC, c, false)
        }
        return if (maxR == null || minR == null || maxC == null || minC == null) null
            else listOf(maxR!! to minR!!, maxC!! to minC!!)
    }

    /**
     * Wait until a CRT is in view: running slightly off the CRT's rate at half-refresh
     * exposure, a CRT shows a band sweeping across a bright area, so a wide run of rows
     * (or columns) is sometimes lit and sometimes dark. Ordinary scenes don't do that.
     * Two sweeps in a row must agree, so waving the phone past a lamp doesn't count.
     */
    /** Watch for a CRT (shown as "CRT found") until the user taps Ready. */
    private suspend fun search(hz: Double, halfRate: Boolean) {
        skipSearch = false
        t = 1e9 / hz
        k = if (halfRate) 2 else 1
        val half = (t / 2).roundToLong()
        val off = (k * t).roundToLong() + sweepOffsetNs()
        iso = 400.coerceIn(camera.isoRange)
        awbLock = false
        focus = null
        apply(listOf(off), half)
        var last: IntRange? = null
        var lastAxis = -1
        var streak = 0
        while (!skipSearch) {
            var bright = Double.NaN
            frames(100) { b -> bright = SyncMath.percentile(Profiles.luma(b), 0.99) }
            if (!bright.isNaN()) {
                val next = SyncMath.nextIso(iso, bright, 85.0, camera.isoRange)
                if (abs(next - iso) > iso * 0.15) { iso = next; apply(listOf(off), half) }
            }
            val sw = sweepProfiles(1500) ?: continue
            var found: Pair<Int, IntRange>? = null
            for ((ax, mm) in sw.withIndex()) {
                val (mx, mn) = mm
                val reg = BandTracker.screenRegion(mx, 0.1) ?: continue
                val swing = reg.map { (mx[it] - mn[it]).toDouble() }.average()
                if (swing >= 50) { found = ax to reg; break }
            }
            if (found != null) {
                val (ax, reg) = found
                val prev = last
                val steady = prev != null && ax == lastAxis &&
                    (minOf(prev.last, reg.last) - maxOf(prev.first, reg.first)).toDouble() /
                    maxOf(prev.last - prev.first, reg.last - reg.first) > 0.7
                streak = if (steady) streak + 1 else 1
                _status.update { it.copy(crtSeen = streak) }
                last = reg; lastAxis = ax
            } else { last = null; lastAxis = -1; streak = 0; _status.update { it.copy(crtSeen = 0) } }
        }
        say("search: Ready tapped (CRT seen: ${_status.value.crtSeen > 0})")
    }

    /** Manual focus (diopters) or null for autofocus; applied without breaking the lock. */
    suspend fun setFocus(diopters: Float?) {
        focus = diopters
        if (pattern.isNotEmpty()) try {
            camera.repeat(HsCamera.Shot(pattern, exposure, iso, awbLock, focus))
            if (diopters == null) camera.triggerAutofocus()
        } catch (_: Exception) {}
        say("focus: ${diopters ?: "auto"}")
    }

    /** Move the band by a fraction of its cycle (manual slider); only ever lengthens frames. */
    fun manualMove(fraction: Double) { pendingManualUs += fraction * t / 1000.0 }

    private suspend fun apply(fds: List<Long>, exp: Long = exposure) {
        pattern = fds; exposure = exp
        try {
            camera.repeat(HsCamera.Shot(fds, exp, iso, awbLock, focus))
        } catch (e: Exception) {
            throw Failure("The camera stopped responding (${e.message}).")
        }
    }

    private suspend fun nudgeUs(phaseShiftUs: Double) {
        // One nudge stretches both frames of a 2-frame batch.
        val perFrame = (phaseShiftUs * 1000 / 2).roundToLong()
        if (perFrame <= 0) return
        try { camera.nudge(perFrame) } catch (e: Exception) { Log.w(log, "nudge", e) }
    }

    private fun now() = SystemClock.uptimeMillis()

    private suspend fun frames(durationMs: Long, each: (Bitmap) -> Unit) {
        val end = now() + durationMs
        while (now() < end) {
            val b = grab()
            if (b != null) { each(b); b.recycle() }
            delay(50)
        }
    }

    private suspend fun sample(durationMs: Long): List<BandTracker.Sample> {
        val out = ArrayList<BandTracker.Sample>()
        val start = now()
        var pf = Double.NaN; var pr = Double.NaN
        frames(durationMs) { b ->
            val e = BandTracker.findEdges(Profiles.profile(b, axis), pf, pr, region = region, span = 6, smoothRadius = 3)
            pf = e.falling; pr = e.rising
            out += BandTracker.Sample(now() - start, e)
        }
        return out
    }

    private suspend fun measure(durationMs: Long): BandTracker.Slope =
        BandTracker.slope(sample(durationMs))
            ?: throw Failure("Lost track of the band. Lock on a plain, bright picture (a white or light screen) with the whole CRT in view, then switch to your game.")

    private suspend fun calibrate(hz: Double, halfRate: Boolean) {
        t = 1e9 / hz
        k = if (halfRate) 2 else 1
        static.clear(); staticAt.clear()
        focus = null
        val half = (t / 2).roundToLong()
        val f0 = (k * t).roundToLong()
        val fps = 1e9 / (k * t)
        iso = 400.coerceIn(camera.isoRange)
        awbLock = false

        set(Phase.Starting, 0.02f)
        apply(listOf(f0), half)
        delay(1200)

        // 1. Brightness.
        set(Phase.Brightness, 0.06f)
        repeat(6) {
            var bright = Double.NaN
            frames(150) { b -> bright = SyncMath.percentile(Profiles.luma(b), 0.99) }
            if (bright.isNaN()) return@repeat
            val next = SyncMath.nextIso(iso, bright, 85.0, camera.isoRange)
            if (abs(next - iso) <= iso * 0.15) return@repeat
            iso = next
            apply(listOf(f0), half)
            delay(250)
        }
        awbLock = true
        apply(listOf(f0), half)

        // 2. Sweep to find the screen.
        set(Phase.FindingScreen, 0.12f)
        apply(listOf(f0 + sweepOffsetNs()), half)
        delay(300)
        var maxR: FloatArray? = null; var minR: FloatArray? = null
        var maxC: FloatArray? = null; var minC: FloatArray? = null
        fun upd(a: FloatArray?, p: FloatArray, hi: Boolean) =
            if (a == null) p.copyOf() else FloatArray(p.size) { if (hi) maxOf(a[it], p[it]) else minOf(a[it], p[it]) }
        frames(2000) { b ->
            val r = Profiles.profile(b, 0); val c = Profiles.profile(b, 1)
            maxR = upd(maxR, r, true); minR = upd(minR, r, false)
            maxC = upd(maxC, c, true); minC = upd(minC, c, false)
        }
        val mr = maxR; val nr = minR; val mc = maxC; val nc = minC
        if (mr == null || nr == null || mc == null || nc == null) throw Failure("No camera picture.")
        val vR = mr.indices.map { (mr[it] - nr[it]).toDouble() }.average()
        val vC = mc.indices.map { (mc[it] - nc[it]).toDouble() }.average()
        axis = if (vR >= vC) 0 else 1
        val maxP = if (axis == 0) mr else mc
        region = BandTracker.screenRegion(maxP, 0.04)
            ?: throw Failure("Couldn't find the CRT screen. Show a plain, bright picture (a white or light screen) and get the whole CRT in view.")
        screen = BandTracker.screenRegion(maxP, 0.0)
        say("sweep: axis $axis of ${maxP.size} px, screen ${screen}, search ${region}; iso $iso")

        // 3. Two-point drift measurement.
        set(Phase.MeasuringDrift, 0.22f)
        // At half rate each µs of frame duration drifts half as fast, so step twice as far.
        val delta = 20_000L * k
        apply(listOf(f0), half); delay(400)
        val s0 = measure(2500).pxPerSec
        set(Phase.MeasuringDrift, 0.32f)
        apply(listOf(f0 + delta), half); delay(400)
        val s1 = measure(2500).pxPerSec
        if (abs(s1 - s0) < 8.0 / k) throw Failure("The band didn't respond to timing changes. Lock on a plain, bright picture (a white or light screen), not game graphics, and check the refresh rate.")
        g = BandTracker.pxPerMicrosecond(s0, s1, delta, fps)
        say("two-point: f0 %d ns s0 %+.2f, +20us s1 %+.2f px/s; g %.5f px/us".format(f0, s0, s1, g))
        val fStar = BandTracker.zeroDriftFrameDuration(f0, s0, delta, s1)
        if (!fStar.isFinite() || abs(fStar - f0) > 300_000) throw Failure("The measured timing doesn't fit ${Presets.label(hz)}. Check the refresh rate.")
        _status.update { it.copy(periodNs = fStar / k, hz = 1e9 * k / fStar) }

        // 4. Mix two camera steps around f*, biased so lengthening corrects what's left.
        set(Phase.MatchingTiming, 0.42f)
        val want = SyncMath.desiredDriftSign(g)
        val n = 20
        var mixed: List<Long>? = null
        var sA = 0.0; var sB = 0.0; var fA = 0L; var fB = 0L
        for ((i, off) in listOf(6_000L * k, 12_000L * k, 24_000L * k).withIndex()) {
            fA = (fStar - off).roundToLong(); fB = (fStar + off).roundToLong()
            set(Phase.MatchingTiming, 0.42f + i * 0.04f)
            apply(listOf(fA), half); delay(400); sA = measure(2000).pxPerSec
            apply(listOf(fB), half); delay(400); sB = measure(2000).pxPerSec
            if (sA * sB < 0) { mixed = listOf(); break }
        }
        say("steps: fA %d %+.2f px/s, fB %d %+.2f px/s".format(fA, sA, fB, sB))
        if (mixed == null) throw Failure("Couldn't find camera timings on both sides of the CRT's rate.")
        var count = SyncMath.mixCount(sA, sB, n, want * 0.6)
        var drift = 0.0
        for (attempt in 0..2) {
            val fds = BandTracker.spread(count, n).map { if (it) fB else fA }
            set(Phase.MatchingTiming, 0.56f + attempt * 0.04f)
            apply(fds, half); delay(500)
            drift = measure(3000).pxPerSec
            pattern = fds
            _status.update { it.copy(driftPxPerSec = drift, mix = "$count/$n") }
            say("mix $count/$n: drift %+.2f px/s (want sign %+.0f)".format(drift, want))
            if (drift * want >= 0 || abs(drift) < 0.25) break
            count = (count + SyncMath.mixStep(sA, sB, want)).coerceIn(0, n)
        }
        holdDrift = drift
        mixA = sA; mixB = sB; mixFA = fA; mixFB = fB; mixCount = count
        val avg = pattern.average()
        _status.update { it.copy(periodNs = avg / k) }

        // 5. Sync exposure, then hide the sliver.
        set(Phase.Hiding, 0.70f)
        val full = (t - 300_000).roundToLong()
        iso = (iso * half.toDouble() / full).roundToInt().coerceIn(camera.isoRange)
        apply(pattern, full)
        delay(700)
        gs = g
        bringIntoView()
        measureSyncSensitivity()
        bringIntoView()
        measureSyncDrift(full)
        bringIntoView()
        val cycle = abs(gs) * t / 1000.0
        val scr = screen!!
        val hiddenPx = cycle - (scr.last - scr.first)
        say("sync: iso $iso, band cycle %.0f px, screen %d px, hidden zone %.0f px".format(cycle, scr.last - scr.first, hiddenPx))
        if (hiddenPx < cycle * 0.12) {
            _status.update { it.copy(hint = "Move the phone back a little so the CRT fills less of the picture. There's no room to hide the band.") }
        }
        hide(attempts = 5)
    }

    /**
     * Measure how far the sliver moves per µs of phase at the sync exposure, with one
     * known nudge. This is the number hiding depends on, so it's measured on the sliver
     * itself rather than trusted from the half-exposure band edges.
     */
    private suspend fun measureSyncSensitivity() {
        val c0 = lines(700)
        if (c0.isEmpty()) { say("sync sensitivity: no line visible to measure; using g"); return }
        val stepUs = (30.0 / abs(g)).coerceIn(200.0, 3000.0)
        nudgeUs(stepUs)
        delay(200)
        val c1 = lines(600)
        markStatic(c0, c1, g * stepUs)
        val m0 = c0.filterNot { isStatic(it) }
        val m1 = c1.filterNot { isStatic(it) }
        say("sync sensitivity: lines $m0 -> $m1 after %.0f us".format(stepUs))
        if (m0.size != 1 || m1.size != 1) { say("sync sensitivity: can't pair the sliver; using g"); return }
        val obs = (m1[0] - m0[0]) / stepUs
        say("sync sensitivity: %.5f px/us (g %.5f)".format(obs, g))
        if (obs * g > 0 && abs(obs) > abs(g) * 0.3 && abs(obs) < abs(g) * 3) gs = obs
    }

    /**
     * The drift that matters is the sliver's, at the sync exposure, and the hold
     * corrects it blind over game graphics for minutes. A 3 s measurement of the
     * half-exposure band edge is only good to about ±1 px/s, which over two minutes
     * walks the sliver out of hiding (seen in the 0.5.3 test at ~1:35). So, while the
     * sliver is still visible, follow it for 8 s; if it drifts the wrong way for
     * lengthening to correct, move the mix one step and measure again.
     */
    private suspend fun measureSyncDrift(full: Long) {
        repeat(2) { attempt ->
            val pts = ArrayList<Pair<Double, Double>>()
            val start = now()
            var tracked: Double? = null
            while (now() - start < 8000) {
                val c = lines(300)
                val pick = if (tracked == null) c.singleOrNull() else c.minByOrNull { abs(it - tracked!!) }?.takeIf { abs(it - tracked!!) < 25 }
                if (pick != null) { tracked = pick; pts += (now() - start) / 1000.0 to pick }
            }
            if (pts.size < 10 || pts.last().first - pts.first().first < 4.0) {
                say("sync drift: couldn't follow the sliver (${pts.size} points); keeping %+.2f px/s".format(holdDrift)); return
            }
            val mt = pts.map { it.first }.average(); val mp = pts.map { it.second }.average()
            val slope = pts.sumOf { (it.first - mt) * (it.second - mp) } / pts.sumOf { (it.first - mt) * (it.first - mt) }
            say("sync drift: %+.2f px/s over %.1f s (%d points; half-exposure estimate %+.2f)".format(slope, pts.last().first - pts.first().first, pts.size, holdDrift))
            holdDrift = slope
            _status.update { it.copy(driftPxPerSec = slope) }
            val want = SyncMath.desiredDriftSign(gs)
            if (slope * want >= 0 || abs(slope) < 0.15 || attempt == 1) return
            mixCount = (mixCount + SyncMath.mixStep(mixA, mixB, want)).coerceIn(0, 20)
            val fds = BandTracker.spread(mixCount, 20).map { if (it) mixFB else mixFA }
            say("sync drift: wrong way for lengthening; mix now $mixCount/20")
            apply(fds, full)
            delay(500)
        }
    }

    /**
     * Make sure the sliver is somewhere we can see it before relying on where it is.
     * "No line found" can also mean it's sitting in the screen's outer margin, which
     * isn't searched (edge glare looks like lines there) but is visible in the video;
     * the 0.5.5 test locked like that. Step it round its cycle about a third of a
     * screen at a time until it shows up in the searched area.
     */
    private suspend fun bringIntoView() {
        if (lines(500).isNotEmpty()) return
        val scr = screen!!
        val stepUs = (0.3 * (scr.last - scr.first) / abs(gs)).coerceIn(300.0, t / 3000.0)
        val steps = (t / 1000.0 / stepUs).toInt() + 1
        for (i in 1..steps) {
            nudgeUs(stepUs)
            delay(200)
            if (lines(400).isNotEmpty()) { say("found the sliver after $i step(s) of %.0f us".format(stepUs)); return }
        }
        say("couldn't find the sliver in a full cycle of steps")
    }

    /** Middle of the part of the band's cycle that never shows on screen. */
    private fun hiddenTarget(): Double {
        val scr = screen!!
        val cycle = abs(gs) * t / 1000.0
        val hidden = cycle - (scr.last - scr.first)
        return scr.last + hidden / 2
    }

    private fun hideShiftUs(from: Double): Double {
        var shift = BandTracker.parkShiftUs(from, hiddenTarget(), gs, t / 1000.0)
        if (shift < 0) shift += t / 1000.0 // only lengthen; a full period round ends in the same place
        return shift
    }

    /** Positions of features that don't move when nudged (screen edge, bezel glare). */
    private val static = ArrayList<Double>()
    private val staticAt = ArrayList<Long>()

    /**
     * Edge features stay ignored; one in the middle of the screen is only ignored for
     * 30 s, so a mistake can't hide the real sliver for the rest of a recording.
     */
    private fun isStatic(x: Double): Boolean {
        val scr = screen ?: return static.any { abs(it - x) <= 9 }
        val edge = (scr.last - scr.first) * 0.12
        return static.indices.any { i ->
            abs(static[i] - x) <= 9 &&
                (static[i] < scr.first + edge || static[i] > scr.last - edge || now() - staticAt[i] < 30_000)
        }
    }

    private fun addStatic(x: Double) { static += x; staticAt += now() }

    /** Steady lines over [durationMs], including static ones. */
    private suspend fun allLines(durationMs: Long): List<Double> {
        val perFrame = ArrayList<List<Double>>()
        frames(durationMs) { b ->
            val (r, gr, bl) = Profiles.channels(b, axis)
            perFrame += BandTracker.findLines(r, gr, bl, region!!)
        }
        return BandTracker.clusterLines(perFrame)
    }

    /** Candidate sliver positions (static features left out). */
    private suspend fun lines(durationMs: Long): List<Double> = allLines(durationMs).filterNot { isStatic(it) }

    /**
     * Lines that were at the same place before and after a nudge that should have
     * moved the sliver by [expectedMovePx] are not the sliver; remember them.
     */
    private fun markStatic(before: List<Double>, after: List<Double>, expectedMovePx: Double) {
        if (abs(expectedMovePx) < 12) return
        for (x in before) if (!isStatic(x) && after.any { abs(it - x) <= 3 }) {
            addStatic(x)
            say("static feature at %.1f (didn't move with the nudge); ignoring it".format(x))
        }
    }

    /** Nudge the sliver into the hidden part of its cycle. */
    private suspend fun hide(attempts: Int) {
        var seen = lines(800)
        var tries = 0
        while (seen.isNotEmpty()) {
            if (tries++ >= attempts) throw Failure("Couldn't hide the band. Try moving the phone back a little, then Re-lock.")
            lastVerify = 0
            val from = verify(seen.first())
            if (from == null) { seen = seen.drop(1).filterNot { isStatic(it) }; continue }
            val shift = hideShiftUs(from)
            say("hide: lines $seen, moving %.1f to target %.1f, nudge %.0f us".format(from, hiddenTarget(), shift))
            nudgeUs(shift)
            delay(250)
            val after = lines(600)
            markStatic(seen, after, gs * shift)
            learn(from, shift, after.filterNot { isStatic(it) })
            seen = after.filterNot { isStatic(it) }
        }
        say("hidden")
        _status.update { it.copy(phase = Phase.Locked, progress = 1f, bandVisible = false) }
    }

    private fun learn(from: Double, shiftUs: Double, after: List<Double>) {
        if (after.size != 1 || shiftUs <= 0) return
        val moved = after[0] - from
        val expected = gs * shiftUs
        if (abs(moved) < 3) return
        val obs = moved / shiftUs
        // Same direction and not a wrap-around: refine the estimate.
        if (obs * gs > 0 && abs(obs) > abs(gs) * 0.4 && abs(obs) < abs(gs) * 2.5) {
            gs = 0.5 * gs + 0.5 * obs
            say("learn: moved %.1f px (expected %.1f); gs now %.5f".format(moved, expected, gs))
        } else say("learn: moved %.1f px (expected %.1f); ignored".format(moved, expected))
    }

    /**
     * Before a big hiding nudge, check that the line at [x] is really the sliver: a
     * small nudge (about 15 px) must move it. Edges and glare stay put; those are
     * marked static. Returns the sliver's new position, or null if it wasn't the sliver.
     */
    private var lastVerify = 0L

    private suspend fun verify(x: Double): Double? {
        // Edges and bezel glare shift a little when the phone moves or focus changes;
        // treat a line close to a known static feature near the screen's edge as that feature.
        val scr = screen!!
        val edge = (scr.last - scr.first) * 0.12
        if ((x < scr.first + edge || x > scr.last - edge) && static.any { abs(it - x) <= 20 }) return null
        // Each test nudge shifts the sliver a little; don't let repeated checks add up.
        if (now() - lastVerify < 3000) return null
        lastVerify = now()
        val smallUs = (15.0 / abs(gs)).coerceIn(150.0, 2000.0)
        nudgeUs(smallUs)
        delay(200)
        val after = allLines(400)
        if (after.any { abs(it - x) <= 3 }) {
            addStatic(x)
            // Undo the test nudge: a further (period - test) brings the sliver back exactly.
            nudgeUs(t / 1000.0 - smallUs)
            say("static feature at %.1f (didn't move with a %.0f us test nudge); ignoring it".format(x, smallUs))
            return null
        }
        val expected = x + gs * smallUs
        val moved = after.filterNot { isStatic(it) }.minByOrNull { abs(it - expected) }
        return if (moved != null && abs(moved - expected) <= 10) moved else expected
    }

    /** Keep the sliver hidden until cancelled. */
    private suspend fun hold() {
        var lastCorrection = now()
        while (true) {
            val manual = pendingManualUs
            if (manual != 0.0) {
                pendingManualUs = 0.0
                var s = manual
                while (s < 0) s += t / 1000.0
                nudgeUs(s)
                delay(300)
            }
            if (now() - lastCorrection >= 5000) {
                val secs = (now() - lastCorrection) / 1000.0
                lastCorrection = now()
                val shift = -holdDrift * secs / gs
                if (shift > 0) nudgeUs(shift)
            }
            val seen = lines(400)
            val visible = seen.isNotEmpty()
            _status.update { it.copy(bandVisible = visible) }
            if (visible) {
                val from = verify(seen.first())
                if (from == null) { _status.update { it.copy(bandVisible = false) }; continue }
                val shift = hideShiftUs(from)
                say("hold: lines $seen, nudge %.0f us".format(shift))
                nudgeUs(shift)
                delay(250)
                val after = lines(400)
                markStatic(seen, after, gs * shift)
                learn(from, shift, after.filterNot { isStatic(it) })
            } else delay(400)
        }
    }
}

/** Brightness profiles of a preview bitmap. */
object Profiles {
    private fun lum(c: Int) = 0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)

    /** axis 0: one value per row (middle 30% of columns); axis 1: per column. */
    fun profile(bmp: Bitmap, axis: Int): FloatArray {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        return if (axis == 0) {
            val x0 = (w * 0.35).toInt(); val x1 = (w * 0.65).toInt()
            FloatArray(h) { y -> var s = 0f; var n = 0; var x = x0; while (x < x1) { s += lum(px[y * w + x]); n++; x += 2 }; s / n }
        } else {
            val y0 = (h * 0.35).toInt(); val y1 = (h * 0.65).toInt()
            FloatArray(w) { x -> var s = 0f; var n = 0; var y = y0; while (y < y1) { s += lum(px[y * w + x]); n++; y += 2 }; s / n }
        }
    }

    /** Per-channel (R, G, B) profiles along [axis], same sampling as [profile]. */
    fun channels(bmp: Bitmap, axis: Int): Triple<FloatArray, FloatArray, FloatArray> {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val len = if (axis == 0) h else w
        val r = FloatArray(len); val g = FloatArray(len); val b = FloatArray(len)
        for (i in 0 until len) {
            var sr = 0f; var sg = 0f; var sb = 0f; var n = 0
            if (axis == 0) {
                var x = (w * 0.35).toInt(); val x1 = (w * 0.65).toInt()
                while (x < x1) { val c = px[i * w + x]; sr += (c shr 16) and 0xFF; sg += (c shr 8) and 0xFF; sb += c and 0xFF; n++; x += 2 }
            } else {
                var y = (h * 0.35).toInt(); val y1 = (h * 0.65).toInt()
                while (y < y1) { val c = px[y * w + i]; sr += (c shr 16) and 0xFF; sg += (c shr 8) and 0xFF; sb += c and 0xFF; n++; y += 2 }
            }
            r[i] = sr / n; g[i] = sg / n; b[i] = sb / n
        }
        return Triple(r, g, b)
    }

    /** Luma of every 4th pixel. */
    fun luma(bmp: Bitmap): FloatArray {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        return FloatArray(px.size / 4) { lum(px[it * 4]) }
    }
}
