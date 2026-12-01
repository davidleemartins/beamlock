package io.github.davidleemartins.beamlock.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LineShapeTest {
    private val region = 40..440
    private val rnd = Random(3)

    /** A strength profile: low noise plus peaks (position to height). */
    private fun strip(vararg peaks: Pair<Double, Double>, noise: Double = 3.0): DoubleArray =
        DoubleArray(467) { i -> if (i in region) noise * rnd.nextDouble() + peaks.sumOf { (x, h) -> if (kotlin.math.abs(i - x) < 1.5) h else 0.0 } else 0.0 }

    @Test fun measuresRollFromTheSliver() {
        val mains = List(8) { 200.0 + it * 0.5 }
        val s = LineShape.measure(mains, mains.map { strip(it + 4 to 40.0, 90.0 to 30.0) }, mains.map { strip(it - 5 to 40.0) }, region)!!
        assertEquals(4.0, s.leftOffset, 1.0)
        assertEquals(-5.0, s.rightOffset, 1.0)
    }

    @Test fun keepsFullWidthLinesOnly() {
        val s = LineShape(4.0, -5.0)
        val left = strip(204.0 to 40.0, 304.0 to 40.0); val right = strip(195.0 to 40.0)
        // 200: the sliver (in both strips). 92: glare, middle only. 300: detail on the left only.
        assertEquals(listOf(200.0), listOf(92.0, 200.0, 300.0).filter { s.crosses(it, left, right, region) })
    }

    @Test fun noMeasurementWithoutTheSliverOnBothSides() {
        val mains = List(8) { 200.0 }
        assertNull(LineShape.measure(mains, mains.map { strip(204.0 to 40.0) }, mains.map { strip() }, region))
    }

    @Test fun busyStripCantRejectTheLine() {
        val f = ShapeFilter(LineShape(0.0, 0.0))
        val busy = DoubleArray(467) { if (it in region) 20.0 + 10 * rnd.nextDouble() else 0.0 }
        assertTrue(LineShape.unreadable(busy, region))
        assertEquals(listOf(200.0), f.filter(listOf(200.0), busy, strip(), region, 0))
    }

    /** 0.8.9: the check rejected the real sliver frame after frame. It must give up. */
    @Test fun turnsItselfOffWhenItRejectsEverything() {
        val f = ShapeFilter(LineShape(0.0, 0.0))
        var t = 0L
        repeat(ShapeFilter.MIN_SEEN) { f.filter(listOf(231.0), strip(150.0 to 40.0), strip(300.0 to 40.0), region, t); t += 50 }
        assertEquals(false, f.enabled)
    }

    @Test fun staysOnWhenOnlyLookAlikesAreRejected() {
        val f = ShapeFilter(LineShape(0.0, 0.0))
        var t = 0L
        repeat(200) { f.filter(listOf(92.0, 200.0), strip(200.0 to 40.0), strip(200.0 to 40.0), region, t); t += 50 }
        assertEquals(true, f.enabled)
    }
}
