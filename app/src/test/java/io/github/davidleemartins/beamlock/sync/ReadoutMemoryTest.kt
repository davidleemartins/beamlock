package io.github.davidleemartins.beamlock.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadoutMemoryTest {
    private fun mem(start: List<Double> = emptyList()): ReadoutMemory {
        var store = start
        return ReadoutMemory({ store }, { store = it })
    }

    /** The two-point readings from David's TV locks (0.8.1–0.8.11), white screen only. */
    private val tvLocks = listOf(-0.03423, -0.03395, -0.03469, -0.03294, -0.03228, -0.03464, -0.04751, -0.04645, -0.03289, -0.04203, -0.03738)

    @Test fun medianIgnoresTheOutliers() {
        val m = mem(tvLocks)
        assertEquals(-0.03464, m.median()!!, 1e-5)
    }

    @Test fun rejectsTheGameScreenReading() {
        val m = mem(tvLocks)
        assertFalse(m.plausible(-0.19966))   // 0.8.10, locked on Genesis game graphics
        assertFalse(m.plausible(0.02862))    // 0.8.6, wrong sign
        assertTrue(m.plausible(-0.04751))
    }

    @Test fun firstLocksOnlyGetTheWideCheck() {
        val m = mem()
        assertTrue(m.plausible(-0.04))
        assertFalse(m.plausible(-0.5))
        assertEquals(-0.04, m.choose(-0.04), 1e-9)
    }

    @Test fun remembersAndKeepsTheNewest() {
        val m = mem()
        repeat(40) { m.remember(-0.03 - it * 1e-4) }
        assertEquals(ReadoutMemory.KEEP, m.values().size)
        assertEquals(-0.0339, m.values().last(), 1e-9)
    }

    @Test fun storageRoundTrips() {
        val s = ReadoutMemory.format(tvLocks)
        assertEquals(tvLocks, ReadoutMemory.parse(s).map { Math.round(it * 1e5) / 1e5 })
    }
}
