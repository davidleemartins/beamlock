package io.github.davidleemartins.beamlock.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BandMotionTest {

    /** A busy "game" picture (random bright and dark rows) with the band moving over it. */
    private fun frames(v: Double, cycle: Double = 600.0, n: Int = 40, dt: Double = 0.05, seed: Int = 1, scroll: Double = 0.0): Pair<List<FloatArray>, List<Double>> {
        val rnd = Random(seed)
        val rows = 280
        val content = FloatArray(rows + 400) { 40f + rnd.nextFloat() * 190f }
        val frames = ArrayList<FloatArray>(); val times = ArrayList<Double>()
        for (k in 0 until n) {
            val t = k * dt
            val off = (scroll * t).toInt()
            frames += FloatArray(rows) { i ->
                val phase = (((i - v * t) % cycle) + cycle) % cycle
                val lit = if (phase < cycle / 2) 1f else 0.15f
                (content[i + off] * lit + rnd.nextFloat() * 4f)
            }
            times += t
        }
        return frames to times
    }

    @Test fun findsBandSpeedOverABusyPicture() {
        for (v in listOf(-200.0, -60.0, 60.0, 200.0)) {
            val (f, t) = frames(v)
            val est = BandMotion.velocity(f, t, 20..260)
            assertEquals("v=$v est=$est", v, est, kotlin.math.abs(v) * 0.08)
        }
    }

    @Test fun edgeTrackerIsFooledByTheSamePicture() {
        // The existing edge tracker sees the picture's own edges: its estimate is not the band speed.
        val (f, t) = frames(60.0)
        val samples = f.mapIndexed { k, p -> BandTracker.Sample((t[k] * 1000).toLong(), BandTracker.findEdges(p, region = 20..260)) }
        val s = BandTracker.slope(samples)
        assertTrue("edge tracker unexpectedly right: ${s?.pxPerSec}", s == null || kotlin.math.abs(s.pxPerSec - 60.0) > 6.0)
    }

    @Test fun toleratesSlowScrolling() {
        val (f, t) = frames(150.0, scroll = 5.0)
        val est = BandMotion.velocity(f, t, 20..260)
        assertEquals(150.0, est, 20.0)
    }

    @Test fun locatesSliverOverBusyPictureByNudging() {
        val rnd = Random(7)
        val rows = 300
        val content = FloatArray(rows) { 40f + rnd.nextFloat() * 190f }
        fun frame(sliver: Int?): Triple<FloatArray, FloatArray, FloatArray> {
            fun ch(k: Float) = FloatArray(rows) { i ->
                val base = content[i] * k + rnd.nextFloat() * 2f
                if (sliver != null && i in sliver..sliver + 2) base * 0.55f else base
            }
            return Triple(ch(1.0f), ch(0.9f), ch(1.1f))
        }
        val found = BandMotion.locateByNudge(frame(120), frame(145), 10..290, 25.0)
        assertEquals(145.0, found, 3.0)
        val hidden = BandMotion.locateByNudge(frame(null), frame(null), 10..290, 25.0)
        assertTrue("found $hidden in a picture without a sliver", hidden.isNaN())
    }
}
