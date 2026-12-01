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
import kotlin.math.ceil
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
    /** Readout-speed readings remembered across locks (null in tests: this lock's own readings only). */
    private val readout: ReadoutMemory? = null,
) {
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status

    private val log = "SyncEngine"
    private var t = 0.0           // refresh period, ns
    private var k = 1             // refreshes per camera frame
    private var axis = 0
    private var region: IntRange? = null      // where to look for lines (slightly inset)
    private var screen: IntRange? = null      // the whole lit screen
    /**
     * Where the hold looks for the line: nearly the whole screen. The calibration region is
     * inset ~12 px (edge glare), but a drifting line first shows up right at the edge, and
     * HoldSim showed that blind strip costing several seconds of visible line each time it
     * comes back (5.3% visible vs 1.2%). Glare there gets marked static by Holder.verify.
     */
    private var lookRegion: IntRange? = null
    /** The screen's extent across the band direction (where the side strips go). */
    private var across: IntRange? = null
    /** Shape check against look-alike lines, once measured on the sliver; null = off. */
    private var shape: LineShape? = null
    /** The shape check as used in the hold; only set while holding (calibration never filters). */
    private var shapeFilter: ShapeFilter? = null
    private var shapeLogAt = 0L

    /** Side strips: 15–35% and 65–85% of the way across the screen. */
    private fun strips(): Pair<IntRange, IntRange>? {
        val a = across ?: return null
        val w = a.last - a.first
        if (w < 40) return null
        return (a.first + (w * 0.15).toInt())..(a.first + (w * 0.35).toInt()) to
            (a.first + (w * 0.65).toInt())..(a.first + (w * 0.85).toInt())
    }

    private fun stripStrength(b: Bitmap, strip: IntRange, reg: IntRange): DoubleArray {
        val (r, g, bl) = Profiles.channels(b, axis, strip)
        return BandTracker.lineStrength(r, g, bl, reg)
    }

    /**
     * Measure where the sliver at [x] shows in the side strips (see [LineShape]). Run while
     * it's clearly visible on a plain picture, during calibration.
     */
    private suspend fun measureShape(x: Double) {
        shape = null
        val st = strips() ?: run { say("shape: couldn't find the screen's width; look-alike check off"); return }
        val reg = region!!
        val mains = ArrayList<Double>(); val lefts = ArrayList<DoubleArray>(); val rights = ArrayList<DoubleArray>()
        frames(800) { b ->
            val (r, g, bl) = Profiles.channels(b, axis)
            val m = BandTracker.scanLines(r, g, bl, reg).lines.minByOrNull { abs(it - x) }?.takeIf { abs(it - x) <= 12 } ?: return@frames
            mains += m; lefts += stripStrength(b, st.first, reg); rights += stripStrength(b, st.second, reg)
        }
        shape = LineShape.measure(mains, lefts, rights, reg)
        val s = shape
        if (s == null) {
            // Say why, so the next log shows what to fix.
            fun side(ps: List<DoubleArray>) = ps.indices.count { i ->
                LineShape.peak(ps[i], (mains[i] - 30).toInt(), (mains[i] + 30).toInt(), reg)?.let { ps[i][it] >= LineShape.threshold(ps[i], reg) } == true }
            say("shape: couldn't follow the sliver across the screen: %d frames with it in the middle, %d/%d with it standing out on the left/right, %d/%d too busy; strips %s and %s of %s; look-alike check off".format(
                mains.size, side(lefts), side(rights), lefts.count { LineShape.unreadable(it, reg) }, rights.count { LineShape.unreadable(it, reg) },
                st.first, st.second, across))
        }
        else say("shape: sliver at %+.1f / %+.1f px in the side strips (%d frames); look-alike check on".format(s.leftOffset, s.rightOffset, mains.size))
    }
    private var gs = 0.0                      // px per µs at the sync exposure (measured on the sliver)
    private var g = 0.0           // px per µs of phase
    private var pattern: List<Long> = emptyList()
    private var exposure = 0L
    private var iso = 400
    private var awbLock = false
    private var holdDrift = 0.0
    private var mixA = 0.0; private var mixB = 0.0; private var mixFA = 0L; private var mixFB = 0L; private var mixCount = 0
    private var tracker: PhaseTracker? = null
    private var driftKnown = 1.0 // 1-sigma of holdDrift, px/s

    companion object {
        const val MIX_N = 60
        /** Largest phase shift sent as one nudge (2 ms longer per frame). */
        const val MAX_NUDGE_US = 4000.0
        /**
         * Honest 1-sigma of the 8 s sync drift measurement, px/s. It was 0.15, but in the
         * 0.8.2 test two measurements a mix change apart disagreed by over 1 px/s with what
         * the change should have done, and the real drift (from the clip) was 2 px/s off.
         * Too much confidence made the tracker ignore the evidence (RealTestsTest).
         */
        const val SYNC_DRIFT_SIGMA = 0.6
        /** Shortening per frame: frames are ~300 µs longer than the exposure. */
        /** Shortening per frame asked for in the calibration test (frames are ~300 µs longer than the exposure). */
        const val SHORTEN_US = 200.0
        /** Most batches in one burst (2 frames each, ~33 ms). */
        const val MAX_BATCHES = 16
        /** Largest backwards move done by shortening (8 batches); beyond it, go the long way. */

        /**
         * How a phase shift is sent: (batches, ns per frame). One nudge stretches (or
         * shrinks) both frames of each 2-frame batch; null if there's nothing to do.
         */
        fun burstPlan(phaseShiftUs: Double, shortenUs: Double = SHORTEN_US): Pair<Int, Long>? {
            if (abs(phaseShiftUs) < 1.0) return null
            if (phaseShiftUs < 0 && shortenUs <= 0) return null
            val perBatchMax = if (phaseShiftUs > 0) MAX_NUDGE_US else 2 * shortenUs
            val n = ceil(abs(phaseShiftUs) / perBatchMax).toInt().coerceIn(1, MAX_BATCHES)
            val perFrame = (phaseShiftUs * 1000 / (2 * n)).roundToLong()
            return if (perFrame == 0L) null else n to perFrame
        }
    }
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

    /**
     * Shift the band's phase by [phaseShiftUs]. Positive lengthens frames (always works);
     * negative shortens them, which only fits in the ~300 µs between frame and exposure,
     * so it's spread over several batches, sized by what calibration measured ([shortenUs]).
     * Either way it all goes in one burst: the 0.8.1/0.8.2 builds sent big moves as
     * separate nudges, which landed ~2 s apart and walked the line across the screen.
     */
    private suspend fun nudgeUs(phaseShiftUs: Double) {
        val (n, perFrame) = burstPlan(phaseShiftUs, if (shortenUs > 0) shortenUs else SHORTEN_US) ?: return
        try { camera.nudge(perFrame, n) } catch (e: Exception) { Log.w(log, "nudge", e) }
    }

    /** Whether shortening frames was seen to move the sliver as expected (see measureSyncSensitivity). */
    /**
     * How much a frame can really be shortened, µs (0 = not at all), measured during
     * calibration. Asking for 190 µs moved the sliver 36-52% as far as expected in all four
     * tests that ran the check: the camera keeps a frame some way longer than its exposure.
     * So shortening works, just only by ~70-100 µs a frame; 0.8.10 and earlier treated that
     * as "doesn't work" and sent every backwards move the long way round, past the screen.
     */
    private var shortenUs = 0.0


    private fun now() = SystemClock.uptimeMillis()

    private suspend fun frames(durationMs: Long, each: (Bitmap) -> Unit) {
        val end = now() + durationMs
        while (now() < end) {
            val b = grab()
            if (b != null) { each(b); b.recycle() }
            delay(50)
        }
    }

    private var lastProfiles: List<FloatArray> = emptyList()
    private var lastTimes: List<Double> = emptyList()

    private suspend fun sample(durationMs: Long): List<BandTracker.Sample> {
        val out = ArrayList<BandTracker.Sample>()
        val profs = ArrayList<FloatArray>(); val times = ArrayList<Double>()
        val start = now()
        var pf = Double.NaN; var pr = Double.NaN
        frames(durationMs) { b ->
            val p = Profiles.profile(b, axis)
            val e = BandTracker.findEdges(p, pf, pr, region = region, span = 6, smoothRadius = 3)
            pf = e.falling; pr = e.rising
            out += BandTracker.Sample(now() - start, e)
            profs += p; times += (now() - start) / 1000.0
        }
        lastProfiles = profs; lastTimes = times
        return out
    }

    /**
     * Band speed. Edge tracking first (precise on a plain picture); if that loses the
     * band, e.g. on game graphics, fall back to [BandMotion], which doesn't care what's
     * on the screen.
     */
    private suspend fun measure(durationMs: Long): BandTracker.Slope {
        val samples = sample(durationMs)
        BandTracker.slope(samples)?.let { return it }
        val v = BandMotion.velocity(lastProfiles, lastTimes, region!!)
        if (v.isFinite()) {
            say("measure: edges lost; picture-independent speed %+.2f px/s".format(v))
            return BandTracker.Slope(v, lastProfiles.size, lastTimes.lastOrNull() ?: 0.0, Double.NaN, "motion")
        }
        throw Failure("Lost track of the band. Lock on a plain, bright picture (a white or light screen) with the whole CRT in view, then switch to your game.")
    }

    /** Average R, G, B profiles over [ms]. */
    private suspend fun meanChannels(ms: Long): Triple<FloatArray, FloatArray, FloatArray>? {
        var acc: Triple<FloatArray, FloatArray, FloatArray>? = null; var n = 0
        frames(ms) { b ->
            val c = Profiles.channels(b, axis)
            val a = acc
            acc = if (a == null) Triple(c.first.copyOf(), c.second.copyOf(), c.third.copyOf())
            else { for (i in a.first.indices) { a.first[i] += c.first[i]; a.second[i] += c.second[i]; a.third[i] += c.third[i] }; a }
            n++
        }
        val a = acc ?: return null
        for (i in a.first.indices) { a.first[i] /= n; a.second[i] /= n; a.third[i] /= n }
        return a
    }

    /**
     * Over a busy picture: move the sliver a known ~25 px and see what changed.
     * Returns its new position, or NaN if it didn't show (most likely hidden).
     */
    /** The real camera behind [Holder]. */
    private val io = object : HoldIo {
        override fun now() = this@SyncEngine.now()
        override suspend fun sleep(ms: Long) = delay(ms)
        override suspend fun shift(us: Double) = nudgeUs(us)
        override suspend fun look(ms: Long): Pair<List<Double>, Boolean> {
            val perFrame = ArrayList<List<Double>>()
            var busy = 0; var total = 0
            val sh = shapeFilter; val st = strips()
            frames(ms) { b ->
                val (r, gr, bl) = Profiles.channels(b, axis)
                val reg = lookRegion ?: region!!
                val sc = BandTracker.scanLines(r, gr, bl, reg)
                total++; if (sc.busy) busy++
                var lines = sc.lines
                if (sh != null && sh.enabled && st != null && lines.isNotEmpty()) {
                    val wasOn = sh.enabled
                    lines = sh.filter(lines, stripStrength(b, st.first, reg), stripStrength(b, st.second, reg), reg, now())
                    if (wasOn && !sh.enabled) say("shape: it rejected nearly every line, so it's the check that's wrong here; look-alike check off")
                }
                perFrame += lines
            }
            if (sh != null && sh.enabled && sh.rejected + sh.unreadable > 0 && now() - shapeLogAt > 30_000) {
                shapeLogAt = now()
                say("shape: last 30 s kept ${sh.kept} line sightings, ignored ${sh.rejected} that didn't cross the screen, ${sh.unreadable} with a side too busy to tell")
                sh.resetCounts()
            }
            return BandTracker.clusterLines(perFrame) to (total > 0 && busy * 2 > total)
        }
        override suspend fun probe(us: Double, expectedPx: Double): Double {
            val before = meanChannels(300) ?: return Double.NaN
            nudgeUs(us)
            delay(150)
            val after = meanChannels(300) ?: return Double.NaN
            return BandMotion.locateByNudge(before, after, region!!, expectedPx)
        }
        override fun takeManualUs(): Double { val m = pendingManualUs; pendingManualUs = 0.0; return m }
        override fun say(msg: String) = this@SyncEngine.say(msg)
        override fun bandVisible(visible: Boolean) = _status.update { it.copy(bandVisible = visible) }
    }

    private fun holder() = Holder(io, marks, screen!!, gs, (_status.value.periodNs ?: t) / 1000.0, shortenUs)

    private suspend fun calibrate(hz: Double, halfRate: Boolean) {
        t = 1e9 / hz
        k = if (halfRate) 2 else 1
        marks.clear(); marks.screen = null; lookRegion = null; across = null; shape = null; shapeFilter = null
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
        marks.screen = screen
        // A screen found much smaller than the view means the sweep only saw the bright parts
        // of a picture (0.8.1 on game graphics: 136 of 467 px, then a lock that couldn't hold).
        // Every white-screen lock so far found 316+ px (68%); the 0.8.10 game-graphics lock
        // that got through at 0.45 found 222 px (48%).
        val found = screen!!
        if (found.last - found.first < maxP.size * 0.55)
            throw Failure("Couldn't see the whole CRT screen. Show a plain, bright picture (a white or light screen), not game graphics, and get the whole CRT in view.")
        // The screen's extent the other way, for the side strips of the shape check.
        across = BandTracker.screenRegion(if (axis == 0) mc else mr, 0.0)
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
        if (readout != null && !readout.plausible(g)) {
            say("readout: g %.5f doesn't fit this phone's past locks (median %s of %d)".format(g,
                readout.median()?.let { "%.5f".format(it) } ?: "-", readout.values().size))
            throw Failure("The timing readings don't look right. Lock on a plain, bright picture (a white or light screen), not game graphics, and keep the phone still until it's locked.")
        }
        val fStar = BandTracker.zeroDriftFrameDuration(f0, s0, delta, s1)
        if (!fStar.isFinite() || abs(fStar - f0) > 300_000) throw Failure("The measured timing doesn't fit ${Presets.label(hz)}. Check the refresh rate.")
        _status.update { it.copy(periodNs = fStar / k, hz = 1e9 * k / fStar) }

        // 4. Mix two camera steps around f*, biased so lengthening corrects what's left.
        set(Phase.MatchingTiming, 0.42f)
        val want = SyncMath.desiredDriftSign(g)
        // 60 batches (2 s) per pattern: three times finer than 20, so the timing mix alone
        // leaves less drift for nudges to correct (see HoldSimulatorTest).
        val n = MIX_N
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
        var count = SyncMath.mixCount(sA, sB, n, want * 0.3)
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
        if (!measureSyncSensitivity()) {
            // The steps are mainly a sanity check (the value used comes from ReadoutMemory), so
            // carry on: refusing here stopped every lock in the 0.8.6/0.8.7 tests. Game-graphics
            // locks like 0.8.1's are caught by the screen-size check after the sweep instead.
            gs = pickGs(Double.NaN)
            say("sync sensitivity: steps didn't confirm it")
        }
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
    /** This lock's step median [steps] (NaN if none) to remember once locked. */
    private var lastSteps = Double.NaN

    /**
     * The px/µs the hold uses: the median of this phone's past locks and this lock's two
     * readings (see [ReadoutMemory]), or g alone before there's any history.
     */
    private fun pickGs(steps: Double): Double {
        lastSteps = steps
        val fresh = if (steps.isFinite() && steps * g > 0) doubleArrayOf(g, steps) else doubleArrayOf(g)
        val v = readout?.choose(*fresh) ?: g
        say("readout: g %.5f, steps %s, %d past readings → using %.5f".format(g,
            if (steps.isFinite()) "%.5f".format(steps) else "-", readout?.values()?.size ?: 0, v))
        return v
    }

    private suspend fun measureSyncSensitivity(): Boolean {
        // Every hold correction is sized with gs, and corrections that keep cancelling the
        // same drift turn a 25% error in gs into a steady creep (HoldSimulatorTest). So take
        // three small steps (~25 px each) and use the median of what the sliver did.
        var c = lines(700)
        if (c.isEmpty()) { say("sync sensitivity: no line visible to measure"); return false }
        val stepUs = (25.0 / abs(g)).coerceIn(200.0, 3000.0)
        val obs = ArrayList<Double>()
        var x = if (c.size == 1) c[0] else null
        var lastLook = now()
        repeat(3) { step ->
            nudgeUs(stepUs)
            delay(200)
            val after = lines(500)
            // The step waits for a burst round, and the sliver drifts meanwhile (0.8.6 test:
            // +2.6 px/s cut 25 px steps to 14-20 px). Take out the drift the mix measured.
            val dt = (now() - lastLook) / 1000.0
            lastLook = now()
            val driftPx = holdDrift * dt
            markStatic(c, after, g * stepUs)
            val moving = after.filterNot { isStatic(it) }
            val from = x ?: c.filterNot { isStatic(it) }.singleOrNull()
            var hit: Double? = null
            if (from != null) {
                // Pair by where the step should have taken it (±60% of the step).
                val expect = from + g * stepUs + driftPx
                hit = moving.minByOrNull { abs(it - expect) }?.takeIf { abs(it - expect) < abs(g * stepUs) * 0.6 }
                if (hit != null) obs += (hit - from - driftPx) / stepUs
                x = hit
            } else x = moving.singleOrNull()
            say("sync sensitivity step %d: from %s, lines %s, static %s, drift %+.1f px; %s".format(step + 1,
                from?.let { "%.1f".format(it) } ?: "?", after.joinToString(prefix = "[", postfix = "]") { "%.1f".format(it) },
                marks.positions.joinToString(prefix = "[", postfix = "]") { "%.1f".format(it) }, driftPx,
                hit?.let { "moved %+.1f".format(it - from!!) } ?: "no match"))
            c = after
        }
        say("sync sensitivity: %s px/us from %d steps of %.0f us (g %.5f)".format(obs.joinToString { "%.5f".format(it) }, obs.size, stepUs, g))
        if (obs.isEmpty()) return false
        val m = obs.sorted()[obs.size / 2]
        // The steps mainly prove the sliver follows the timing as it should. Both they and g
        // scatter from lock to lock (±20%), so the value used is the median over this phone's
        // locks (pickGs, ReadoutMemory).
        if (!(m * g > 0 && abs(m) > abs(g) * 0.3 && abs(m) < abs(g) * 3)) {
            say("sync sensitivity: steps (median %.5f) don't fit g %.5f".format(m, g)); return false
        }
        gs = pickGs(m)
        x?.let { measureShape(it) }
        // Can we move the sliver backwards by shortening frames? Then hold corrections go
        // the short way instead of a whole cycle round. Test it on the sliver we just followed.
        val from = x
        shortenUs = 0.0
        if (from != null) {
            val plan = burstPlan(-stepUs)!!
            val askedUs = -plan.second / 1000.0
            val t0 = now()
            nudgeUs(-stepUs)
            delay(200)
            val after = lines(500).filterNot { isStatic(it) }
            val driftPx = holdDrift * (now() - t0) / 1000.0
            val want = -gs * stepUs
            // The sliver moves the expected way, but maybe only part of the way.
            val hit = after.filter { val m = it - from - driftPx; m * want > 0 && abs(m) <= abs(want) + 8 }
                .maxByOrNull { abs(it - from) }
            val fraction = hit?.let { (it - from - driftPx) / want } ?: 0.0
            if (fraction >= 0.2) shortenUs = (0.8 * fraction.coerceAtMost(1.0) * askedUs).coerceAtLeast(20.0)
            say("shorten test: asked %.0f us a frame, sliver %.1f moved %s of the expected %+.1f px; %s".format(
                askedUs, from, hit?.let { "%.0f%%".format(100 * fraction) } ?: "none", want,
                if (shortenUs > 0) "shortening by up to %.0f us a frame".format(shortenUs) else "shortening not used"))
        }
        return true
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
            driftKnown = SYNC_DRIFT_SIGMA
            val perCount = (mixB - mixA) / MIX_N
            val target = want * 0.25
            val steps = if (perCount == 0.0) 0 else ((target - slope) / perCount).roundToInt()
            if (steps == 0 || attempt == 1) return
            mixCount = (mixCount + steps).coerceIn(0, MIX_N)
            val fds = BandTracker.spread(mixCount, MIX_N).map { if (it) mixFB else mixFA }
            say("sync drift: moving the mix $steps step(s) to $mixCount/$MIX_N (aiming %+.2f px/s)".format(target))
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

    /** Features that don't move when nudged (screen edge, bezel glare). */
    private val marks = StaticMarks()
    private fun isStatic(x: Double) = marks.isStatic(x, now())
    private fun addStatic(x: Double) = marks.add(x, now())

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
            val x = seen.first()
            val from = holder().verify(x, force = true)
            if (from == null) {
                // Static (marked): drop it. Inconclusive (nothing found where it should have
                // moved): look again; it still counts as a try. 0.8.9 dropped it and said
                // "hidden" with the line in the middle of the screen.
                seen = if (isStatic(x)) seen.drop(1).filterNot { isStatic(it) } else lines(800)
                continue
            }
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
        // A completed lock's readings join the phone's history.
        readout?.remember(*(if (lastSteps.isFinite() && lastSteps * g > 0) doubleArrayOf(g, lastSteps) else doubleArrayOf(g)))
        _status.update { it.copy(phase = Phase.Locked, progress = 1f, bandVisible = false) }
    }

    private fun learn(from: Double, shiftUs: Double, after: List<Double>) {
        if (after.size != 1 || shiftUs <= 0) return
        val moved = after[0] - from
        val expected = gs * shiftUs
        if (abs(moved) < 3) return
        val obs = moved / shiftUs
        // Logged only: gs is the readout speed (g); a single move is too noisy to change it.
        say("learn: moved %.1f px (expected %.1f, %.5f px/us observed)".format(moved, expected, obs))
    }

    /**
     * Keep the sliver hidden until cancelled (see [Holder.hold]).
     */
    private suspend fun hold() {
        val scr = screen!!
        // A whole-period nudge must bring the sliver back exactly, so use the CRT's measured period.
        val periodUs = (_status.value.periodNs ?: t) / 1000.0
        val cycle = abs(gs) * periodUs
        val pt = PhaseTracker(cycle, scr.first.toDouble(), scr.last.toDouble(), hiddenTarget(), holdDrift, driftKnown)
        tracker = pt
        lookRegion = (scr.first + 4)..(scr.last - 4)
        shapeFilter = shape?.let { ShapeFilter(it) }
        say("hold: tracker cycle %.0f px, screen %d..%d, drift %+.2f ±%.2f px/s, gs %.5f, shortening %s".format(cycle, scr.first, scr.last, holdDrift, driftKnown, gs, if (shortenUs > 0) "%.0f us".format(shortenUs) else "off"))
        holder().hold(pt)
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
        val other = if (axis == 0) bmp.width else bmp.height
        return channels(bmp, axis, (other * 0.35).toInt() until (other * 0.65).toInt())
    }

    /** Per-channel profiles along [axis], averaged over [across] (the other direction). */
    fun channels(bmp: Bitmap, axis: Int, across: IntRange): Triple<FloatArray, FloatArray, FloatArray> {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val len = if (axis == 0) h else w
        val lim = (if (axis == 0) w else h) - 1
        val a0 = across.first.coerceIn(0, lim); val a1 = across.last.coerceIn(a0, lim)
        val r = FloatArray(len); val g = FloatArray(len); val b = FloatArray(len)
        for (i in 0 until len) {
            var sr = 0f; var sg = 0f; var sb = 0f; var n = 0
            var k = a0
            while (k <= a1) {
                val c = if (axis == 0) px[i * w + k] else px[k * w + i]
                sr += (c shr 16) and 0xFF; sg += (c shr 8) and 0xFF; sb += c and 0xFF; n++; k += 2
            }
            if (n == 0) n = 1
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
