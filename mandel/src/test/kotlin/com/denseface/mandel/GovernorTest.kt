package com.denseface.mandel

import org.junit.Assert.assertEquals
import org.junit.Test

class GovernorTest {
    private var t = 0L
    /** Feeds 2 s of frames at [ms] (one 2 s window). */
    private fun Governor.window(ms: Double) { repeat(20) { t += 100; add(ms) } }

    private fun viewer() = Governor(256, loMs = 13.3, hiMs = 26.7, budgetMs = 33.3, scales = Governor.VIEWER_SCALES, clock = { t })

    @Test fun faceGovernorUnchanged() {
        val g = Governor(clock = { t })
        g.window(60.0); assertEquals(307, g.nMax); assertEquals(1.0, g.scale, 0.0)
        g.window(10.0); assertEquals(383, g.nMax)
        repeat(20) { g.window(60.0) }; assertEquals(Governor.MIN, g.nMax)
    }

    @Test fun viewerDropsResolutionBeforeIterations() {
        val g = viewer()
        g.window(35.0)   // 480 px deep dive: 35 x 0.81 = 28.4 fits at 0.9
        assertEquals(0.9, g.scale, 0.0); assertEquals(256, g.nMax)
        g.window(34.0)   // still over at 0.9: 34 x (0.8/0.9)^2 = 26.9 fits at 0.8
        assertEquals(0.8, g.scale, 0.0); assertEquals(256, g.nMax)
    }

    @Test fun viewerJumpsSeveralLevelsWhenFarOver() {
        val g = viewer()
        g.window(55.0)
        assertEquals(0.7, g.scale, 0.0)   // 55 x 0.64 = 35.2 > 30; 55 x 0.49 = 27.0 fits
    }

    @Test fun viewerOnlyCutsIterationsAtLowestScale() {
        val g = viewer()
        repeat(5) { g.window(100.0) }
        assertEquals(0.6, g.scale, 0.0)
        assertEquals(true, g.nMax < 256)
    }

    @Test fun viewerClimbsBackWithHysteresis() {
        val g = viewer()
        g.window(35.0); assertEquals(0.9, g.scale, 0.0)
        g.window(25.0)   // 25 / 0.81 = 30.9 > 26.7: stay
        assertEquals(0.9, g.scale, 0.0)
        g.window(20.0)   // 20 / 0.81 = 24.7 < 26.7: back to native
        assertEquals(1.0, g.scale, 0.0)
        g.window(20.0); assertEquals(256, g.nMax)   // between lo and hi: no change
    }

    @Test fun faceScalesNativeDownTo300() {
        val px = Governor.faceScales(480).map { Math.round(480 * it).toInt() }
        assertEquals(listOf(480, 420, 360, 300), px)
        assertEquals(listOf(1.0), Governor.faceScales(300).toList())
        assertEquals(426, Math.round(426 * Governor.faceScales(426)[0]).toInt())
        assertEquals(300, Math.round(426 * Governor.faceScales(426).last()).toInt())
    }

    @Test fun faceAt480DropsToFitBudgetThenClimbs() {
        val g = Governor.face(480, clock = { t })
        g.window(110.0)   // native too slow: 110 x (360/480)^2 = 61.9 < 67.5 fits at 360
        assertEquals(0.75, g.scale, 1e-9); assertEquals(384, g.nMax)
        g.window(40.0)    // 40 x (420/360)^2 = 54.4 < 60: one step up
        assertEquals(0.875, g.scale, 1e-9)
        g.window(40.0)    // 40 x (480/420)^2 = 52.2 < 60: native again
        assertEquals(1.0, g.scale, 1e-9)
    }
}
