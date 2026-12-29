package com.denseface.mandel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StepWindowTest {
    /** Feeds n steps from count c0 at t0, one every dtMs; returns the last result. */
    private fun steps(w: StepWindow, t0: Long, c0: Long, n: Int, dtMs: Long): Boolean {
        var r = false
        for (i in 1..n) r = w.add(t0 + i * dtMs, c0 + i)
        return r
    }

    /** The default rule since 2.13 (n71v): 20 steps, no gap over 1.5 s. */
    @Test fun defaultNeedsTwentySteadySteps() {
        val w = StepWindow()
        w.add(0, 100)
        assertFalse(steps(w, 10_000, 100, 19, 550))
        assertTrue(w.add(10_000 + 20 * 550, 120))
    }

    /** Piano (n71v): steady runs of 10-15 step-like events with short breaks don't count. */
    @Test fun defaultIgnoresPianoRunsOfFifteen() {
        val w = StepWindow()
        w.add(0, 100)
        var c = 100L; var t = 0L
        repeat(20) {
            t += 2_000
            repeat(15) { t += 500; c++; assertFalse(w.add(t, c)) }
        }
    }

    @Test fun ignoredStepsBreakTheRun() {
        val w = StepWindow()
        w.add(0, 100)
        assertFalse(steps(w, 0, 100, 15, 550))
        assertFalse(w.add(15 * 550 + 550, 116, ignore = true))
        assertFalse(steps(w, 9_000, 116, 15, 550))  // 15 + 15 across an ignored sample isn't 20
    }

    @Test fun aShortWalkCounts() {
        val w = StepWindow(10, 2_000)
        assertFalse(w.add(0, 100))  // baseline
        assertFalse(steps(w, 60_000, 100, 9, 550))
        assertTrue(w.add(60_000 + 10 * 550, 110))
    }

    @Test fun firstSampleIsOnlyABaseline() = assertFalse(StepWindow(10, 2_000).add(0, 5000))

    @Test fun aSingleStepDoesnt() {
        val w = StepWindow(10, 2_000)
        w.add(0, 100)
        assertFalse(w.add(600_000, 101))
    }

    /** Piano (45gt): stray steps in small clusters a few seconds apart, never a steady run. */
    @Test fun pianoClustersDont() {
        val w = StepWindow(10, 2_000)
        w.add(0, 100)
        var c = 100L; var t = 0L
        repeat(30) {
            t += 4_000  // pause between clusters
            for (i in 1..3) { t += 500; c += 1; assertFalse(w.add(t, c)) }
        }
    }

    /** The old rule's trigger: 4 steps within 30 s. */
    @Test fun fourStepsInThirtySecondsDont() {
        val w = StepWindow(10, 2_000)
        w.add(0, 100)
        assertFalse(steps(w, 0, 100, 4, 7_000))
    }

    @Test fun stepsSpreadOverMinutesDont() {
        val w = StepWindow(10, 2_000)
        for (i in 0..20) assertFalse(w.add(i * 20_000L, 100L + i))
    }

    @Test fun aPauseRestartsTheRun() {
        val w = StepWindow(10, 2_000)
        w.add(0, 100)
        assertFalse(steps(w, 0, 100, 8, 600))
        assertFalse(steps(w, 10_000, 108, 8, 600))  // 3 s+ pause: 8 + 8 isn't a run
        assertTrue(steps(w, 14_800, 116, 2, 600))   // ...but 10 in a row is
    }

    @Test fun aBatchedBurstAtCadenceCounts() {
        val w = StepWindow(10, 2_000)
        w.add(0, 100)
        assertTrue(w.add(6_000, 112))  // 12 steps in 6 s, delivered as one sample
    }

    @Test fun aJumpSpreadOverMinutesIsOneStep() {
        val w = StepWindow(10, 2_000)
        w.add(0, 100)
        assertFalse(w.add(600_000, 112))
        assertEquals(1L, w.runSteps)
    }

    @Test fun counterResetIsABaseline() {
        val w = StepWindow(10, 2_000)
        w.add(0, 100)
        assertFalse(w.add(1000, 2))
        assertFalse(w.add(2000, 3))
    }
}

class WalkTest {
    private fun feed(w: Walk, sw: StepWindow, t: Long, n: Long) {
        val moved = sw.add(t, n)
        w.add(t, n, moved, sw.baseMs, sw.baseCount)
    }

    @Test fun walkCountsFromTheFirstStep() {
        val w = Walk(); val sw = StepWindow(10, 2_000)
        feed(w, sw, 0, 100)
        for (i in 1..10L) feed(w, sw, 100_000 + i * 600, 100 + i)
        assertTrue(w.walking(106_000))
        assertEquals(100_600L, w.startMs)
        assertEquals(10L, w.steps)
        for (i in 11..60L) feed(w, sw, 100_000 + i * 600, 100 + i)
        assertEquals(60L, w.steps)
        assertTrue(w.walking(136_000 + 59_000))
        assertFalse(w.walking(136_000 + 61_000))
    }

    @Test fun aPauseEndsTheWalkAndTheNextStartsAfresh() {
        val w = Walk(); val sw = StepWindow(10, 2_000)
        feed(w, sw, 0, 100)
        for (i in 1..12L) feed(w, sw, i * 600, 100 + i)
        feed(w, sw, 200_000, 113)  // a stray step after a long pause: no new walk yet
        assertFalse(w.walking(200_000 + 61_000))
        for (i in 1..9L) feed(w, sw, 200_000 + i * 600, 113 + i)
        assertTrue(w.walking(206_000))
        assertEquals(200_000L, w.startMs)
        assertEquals(10L, w.steps)
    }

    @Test fun fewStepsAreNoWalk() {
        val w = Walk(); val sw = StepWindow(10, 2_000)
        feed(w, sw, 0, 100); for (i in 1..5L) feed(w, sw, i * 600, 100 + i)
        assertFalse(w.walking(3000))
    }

    @Test fun batchedBurstStartsAWalkAtTheBaseline() {
        val w = Walk(); val sw = StepWindow(10, 2_000)
        feed(w, sw, 0, 100)
        feed(w, sw, 20_000, 140)
        assertEquals(0L, w.startMs)
        assertEquals(40L, w.steps)
    }
}
