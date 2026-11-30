package io.github.davidleemartins.beamlock.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sign

class SyncMathTest {

    private fun drift(sA: Double, sB: Double, c: Int, n: Int) = sA + (sB - sA) * c / n

    @Test fun mixCountLandsOnTargetSide() {
        val sA = -9.3; val sB = 10.4; val n = 20
        for (target in listOf(-0.6, 0.6)) {
            val c = SyncMath.mixCount(sA, sB, n, target)
            val d = drift(sA, sB, c, n)
            assertEquals(sign(target), sign(d), 0.0)
            assertTrue("drift $d too far from $target", kotlin.math.abs(d - target) <= 1.0)
        }
    }

    @Test fun mixCountWorksWhenBIsNegative() {
        val c = SyncMath.mixCount(8.0, -12.0, 20, -0.5)
        assertTrue(drift(8.0, -12.0, c, 20) < 0)
    }

    @Test fun mixStepMovesDriftTheRightWay() {
        val sA = -9.0; val sB = 11.0; val n = 20; val c = 9
        val step = SyncMath.mixStep(sA, sB, wantSign = -1.0)
        assertTrue(drift(sA, sB, c + step, n) < drift(sA, sB, c, n))
        val step2 = SyncMath.mixStep(11.0, -9.0, wantSign = -1.0)
        assertTrue(drift(11.0, -9.0, c + step2, n) < drift(11.0, -9.0, c, n))
    }

    @Test fun desiredSignMakesCorrectionsLengthen() {
        // Correction shift = -drift * seconds / g must be positive (longer frames).
        for (g in listOf(-0.05, 0.05)) {
            val drift = SyncMath.desiredDriftSign(g) * 0.6
            assertTrue(-drift * 5 / g > 0)
        }
    }

    @Test fun nextIsoScalesAndClamps() {
        assertEquals(200, SyncMath.nextIso(100, 55.0, 110.0, 50..3200))
        assertEquals(50, SyncMath.nextIso(100, 255.0, 110.0, 50..3200))
        assertEquals(3200, SyncMath.nextIso(2000, 2.0, 110.0, 50..3200))
    }

    @Test fun frameClockHandlesInventedBatchTimestamps() {
        val t = 16_640_000.0 // ns per real frame
        val clock = FrameClock(t)
        val idx = (0 until 40).map { i ->
            val batchStart = (i / 2) * 2 * t
            val ts = if (i % 2 == 0) batchStart else batchStart + 8_333_333.0 // invented
            clock.indexOf((ts / 1000).toLong())
        }
        assertEquals((0L until 40L).toList(), idx)
    }

    @Test fun frameClockHalfRate() {
        val t = 33_280_000.0
        val clock = FrameClock(t)
        val idx = (0 until 20).map { i ->
            val ts = (i / 2) * 2 * t + if (i % 2 == 1) 8_333_333.0 else 0.0
            clock.indexOf((ts / 1000).toLong())
        }
        assertEquals((0L until 20L).toList(), idx)
    }

    @Test fun frameClockLeavesGapForDroppedFrame() {
        val t = 16_640_000.0
        val clock = FrameClock(t)
        val idx = listOf(0, 1, 2, 4, 5).map { clock.indexOf((it * t / 1000).toLong()) }
        assertEquals(listOf(0L, 1L, 2L, 4L, 5L), idx)
    }

    @Test fun frameClockLongRecordingWithSlightlyWrongPeriod() {
        val t = 16_640_000.0
        val clock = FrameClock(t * 0.9993) // period estimate 0.07% short
        val idx = (0 until 20_000).map { i ->
            val ts = (i / 2) * 2 * t + if (i % 2 == 1) 8_333_333.0 else 0.0
            clock.indexOf((ts / 1000).toLong())
        }
        assertEquals((0L until 20_000L).toList(), idx)
    }

    @Test fun frameClockRealTimestamps() {
        val t = 16_640_000.0
        val clock = FrameClock(t)
        val idx = (0 until 100).map { clock.indexOf((it * t * 1.0007 / 1000).toLong()) }
        assertEquals((0L until 100L).toList(), idx)
    }
}

class FindLineTest {
    private fun screen(n: Int, f: (Int) -> Triple<Float, Float, Float>): Triple<FloatArray, FloatArray, FloatArray> {
        val r = FloatArray(n); val g = FloatArray(n); val b = FloatArray(n)
        for (i in 0 until n) { val (a, c, d) = f(i); r[i] = a; g[i] = c; b[i] = d }
        return Triple(r, g, b)
    }

    @Test fun findsColoredLineOnBrightScreen() {
        // Nearly clipped white screen with shading, and a red/cyan line at row 150.
        val (r, g, b) = screen(270) { i ->
            val shade = 230f - kotlin.math.abs(i - 135) * 0.2f
            when (i) {
                in 148..150 -> Triple(shade - 10f, shade - 60f, shade - 90f)
                151 -> Triple(shade - 40f, shade, shade + 5f)
                else -> Triple(shade, shade, shade + 4f)
            }
        }
        val c = BandTracker.findLine(r, g, b, 20..250)
        org.junit.Assert.assertTrue("found $c", c in 147.0..152.0)
    }

    @Test fun ignoresCleanShadedScreen() {
        val (r, g, b) = screen(270) { i -> val s = 200f - kotlin.math.abs(i - 135) * 0.5f; Triple(s, s, s) }
        org.junit.Assert.assertTrue(BandTracker.findLine(r, g, b, 20..250).isNaN())
    }

    @Test fun findsDarkLineToo() {
        val (r, g, b) = screen(270) { i -> val s = if (i in 99..102) 90f else 180f; Triple(s, s, s) }
        val c = BandTracker.findLine(r, g, b, 20..250)
        org.junit.Assert.assertTrue("found $c", c in 99.0..102.0)
    }
}

class FindLineBusyTest {
    @Test fun busyPictureReportsNothing() {
        val n = 270
        val r = FloatArray(n) { if ((it / 9) % 2 == 0) 200f else 60f }
        org.junit.Assert.assertTrue(BandTracker.findLine(r, r.copyOf(), r.copyOf(), 20..250).isNaN())
    }
}

class FindLinesTest {
    @Test fun findsTwoLinesAndClusters() {
        val n = 300
        val r = FloatArray(n) { i -> when (i) { in 60..62 -> 120f; in 200..202 -> 150f; else -> 220f } }
        val lines = BandTracker.findLines(r, r.copyOf(), r.copyOf(), 20..280)
        org.junit.Assert.assertEquals(2, lines.size)
        org.junit.Assert.assertTrue(lines[0] in 59.0..63.0 && lines[1] in 199.0..203.0)
        val c = BandTracker.clusterLines(listOf(listOf(61.0, 201.0), listOf(62.0), listOf(60.5, 200.0), listOf(140.0)))
        org.junit.Assert.assertEquals(2, c.size)
    }
}
