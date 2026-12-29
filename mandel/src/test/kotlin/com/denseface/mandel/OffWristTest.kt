package com.denseface.mandel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Off the wrist / on the charger counts as neither still nor moving (magic-todo n71v). */
class OffWristTest {
    private val MIN = 60_000L

    @Test fun offSpellIsLeftOutOfTheStillTime() {
        val o = OffWrist()
        // still since 0; off at 30 min, back on at 2 h 30 min
        assertEquals(0L, o.set(true, 30 * MIN, 0L))
        assertEquals(30 * MIN, o.frozenStillMs(0L))
        val last = o.set(false, 150 * MIN, 0L)!!
        assertEquals(120 * MIN, last)             // shifted by the 2 h off
        assertEquals(30 * MIN, 150 * MIN - last)  // still time carries on from 30 min
        assertNull(o.frozenStillMs(last))
    }

    @Test fun stepsWhileOffAreOff() {
        val o = OffWrist()
        o.set(true, 10 * MIN, 0L)
        assertTrue(o.offAt(20 * MIN))
        o.set(false, 30 * MIN, 0L)
        assertTrue(o.offAt(25 * MIN))   // late batch from the off spell
        assertFalse(o.offAt(31 * MIN))
        assertFalse(o.offAt(5 * MIN))
    }

    @Test fun repeatedOffKeepsTheFirstStart() {
        val o = OffWrist()
        o.set(true, 10 * MIN, 0L); o.set(true, 20 * MIN, 0L)
        assertEquals(10 * MIN, o.offSinceMs)
    }

    @Test fun neverMovedStaysNull() {
        val o = OffWrist()
        o.set(true, 10 * MIN, null)
        assertNull(o.set(false, 20 * MIN, null))
    }

    @Test fun formatMatchesTheFace() {
        assertEquals("5m", OffWrist.format(5 * MIN))
        assertEquals("2h", OffWrist.format(120 * MIN))
        assertEquals("1h 5m", OffWrist.format(65 * MIN))
    }
}
