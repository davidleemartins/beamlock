package io.github.davidleemartins.beamlock.sync

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.abs

class PhaseTrackerTest {
    /** The 0.8.1 test: 25 s hidden, then the line turns up 278 px from the estimate. */
    @Test fun bigMissMovesPositionNotDrift() {
        val t = PhaseTracker(570.0, 263.0, 399.0, initialPos = 606.0 % 570, initialDrift = 0.24, driftSigma = 1.0)
        t.predict(25.0)
        t.sighted(328.9)
        assertEquals(328.9, t.pos, 0.5)
        assertEquals(0.24, t.drift, 0.01)
        assertEquals(1, t.reanchors)
    }

    /** Ordinary sightings still refine the drift. */
    @Test fun smallMissStillLearnsDrift() {
        val t = PhaseTracker(570.0, 263.0, 399.0, initialPos = 300.0, initialDrift = 0.0, driftSigma = 1.0)
        t.predict(20.0)
        t.sighted(310.0) // 0.5 px/s of drift we didn't know about
        assertEquals(0, t.reanchors)
        assert(abs(t.drift - 0.5) < 0.2) { "drift ${t.drift}" }
    }
}
