package io.github.davidleemartins.beamlock.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LineShapeTest {
    @Test fun measuresRollFromTheSliver() {
        // Phone rolled a little: the sliver sits 4 px lower on the left, 5 px higher on the right.
        val mains = List(8) { 200.0 + it * 0.5 }
        val s = LineShape.measure(mains, mains.map { listOf(it + 4, 90.0) }, mains.map { listOf(it - 5) })!!
        assertEquals(4.0, s.leftOffset, 0.01)
        assertEquals(-5.0, s.rightOffset, 0.01)
    }

    @Test fun keepsFullWidthLinesOnly() {
        val s = LineShape(4.0, -5.0)
        // 200: the sliver (in both strips). 92: glare near the edge, only in the middle strip.
        // 300: picture detail on the left only.
        val kept = s.fullWidth(listOf(92.0, 200.0, 300.0), left = listOf(204.5, 304.0), right = listOf(194.0))
        assertEquals(listOf(200.0), kept)
    }

    @Test fun noMeasurementWithoutTheSliverOnBothSides() {
        val mains = List(8) { 200.0 }
        assertNull(LineShape.measure(mains, mains.map { listOf(204.0) }, mains.map { emptyList() }))
    }

    @Test fun unreadableStripKeepsTheLine() {
        val f = ShapeFilter(LineShape(0.0, 0.0))
        assertEquals(listOf(200.0), f.filter(listOf(200.0), emptyList(), true, emptyList(), false, 0))
    }

    /** 0.8.9: the check rejected the real sliver frame after frame. It must give up. */
    @Test fun turnsItselfOffWhenItRejectsEverything() {
        val f = ShapeFilter(LineShape(0.0, 0.0))
        var t = 0L
        repeat(ShapeFilter.MIN_SEEN) { f.filter(listOf(231.0), listOf(150.0), false, listOf(300.0), false, t); t += 50 }
        assertEquals(false, f.enabled)
        assertEquals(listOf(231.0), f.filter(listOf(231.0), emptyList(), false, emptyList(), false, t))
    }

    @Test fun staysOnWhenOnlyLookAlikesAreRejected() {
        val f = ShapeFilter(LineShape(0.0, 0.0))
        var t = 0L
        // Sliver at 200 crosses the screen; glare at 92 doesn't.
        repeat(200) { f.filter(listOf(92.0, 200.0), listOf(200.0), false, listOf(200.0), false, t); t += 50 }
        assertEquals(true, f.enabled)
    }
}
