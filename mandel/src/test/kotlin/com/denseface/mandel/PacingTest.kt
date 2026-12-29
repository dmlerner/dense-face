package com.denseface.mandel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.PriorityQueue
import java.util.Random
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

class PacingTest {
    @Test
    fun fifoServesInOrderThenRepeats() {
        val q = FrameQueue<Int>(fifo = true)
        assertEquals(null, q.take(0))
        q.push(1, 0); q.push(2, 100); q.push(3, 200)
        assertEquals(1, q.take(250)); assertEquals(2, q.take(350)); assertEquals(3, q.take(450))
        assertEquals(3, q.take(550))   // empty: the last frame again
        assertEquals(1, q.counts()[0])
        val l = FrameQueue<Int>(fifo = false)
        l.push(0, 0); assertEquals(0, l.take(50))
        l.push(1, 100); l.push(2, 200)
        assertEquals(2, l.take(250))
        assertEquals(1, l.counts()[1])  // frame 1 was never shown
    }

    /**
     * The face pipeline as measured on the watch (rsza, 2026-11-29): a tick every 100 ms, GPU 26-69 ms, the
     * request sent when the frame is done, the fetch ~250 ms after the request with some jitter. Counts the
     * fetches that show the same frame again or skip one, for 1.8's "newest frame" and 1.9's FIFO.
     */
    private fun simulate(fifo: Boolean, jitterMs: Int, seconds: Int = 600, seed: Long = 7): IntArray {
        val rnd = Random(seed)
        val q = FrameQueue<Int>(fifo)
        // events: (time, kind) kind 0 = tick, 1 = render done, 2 = fetch
        val ev = PriorityQueue<LongArray>(compareBy { it[0] })
        ev.add(longArrayOf(0, 0))
        var frame = 0
        val end = seconds * 1000L
        var nextDue = 0L
        while (ev.isNotEmpty()) {
            val (t, kind) = ev.poll().let { it[0] to it[1] }
            if (t > end) break
            when (kind) {
                0L -> {
                    if (fifo && q.size() >= FrameQueue.MAX) { ev.add(longArrayOf(t + 10, 0)); continue }
                    ev.add(longArrayOf(t + 26 + rnd.nextInt(44), 1))
                }
                1L -> {
                    q.push(++frame, t)
                    ev.add(longArrayOf(t + 250 + (if (jitterMs > 0) rnd.nextInt(2 * jitterMs + 1) - jitterMs else 0), 2))
                    nextDue = if (t - nextDue in 0..100) nextDue + 100 else t + 100
                    ev.add(longArrayOf(maxOf(t + 1, nextDue), 0))
                }
                else -> q.take(t)
            }
        }
        return q.counts()
    }

    @Test
    fun fifoRemovesHeldAndSkippedFrames() {
        for (jit in listOf(0, 20, 50)) {
            val latest = simulate(false, jit)
            val fifo = simulate(true, jit)
            println("jitter ±$jit ms: latest dup=${latest[0]} skip=${latest[1]} of ${latest[2]}; fifo dup=${fifo[0]} skip=${fifo[1]} of ${fifo[2]}")
            assertEquals("fifo never skips", 0, fifo[1])
            assertTrue("fifo holds a frame in under 1% of fetches", fifo[0] < fifo[2] / 100)
            assertTrue("fifo keeps the frame rate", fifo[2] > latest[2] * 0.97)
            if (jit >= 20) assertTrue("latest stutters with jitter", latest[0] + latest[1] > 20 * (fifo[0] + fifo[1] + 1))
        }
    }

    /** 1 h of the Mandelbrot autopilot at 10 fps: the smoothed camera keeps close and has no velocity steps. */
    @Test
    fun smootherSoakMandelbrot() = smootherSoak(julia = false, frames = 3600 * 10)

    @Test
    fun smootherSoakJulia() = smootherSoak(julia = true, frames = 1200 * 10)

    private fun smootherSoak(julia: Boolean, frames: Int) {
        val jd = JuliaDive(99L)
        val ap = if (julia) jd.view else Autopilot(4242L)
        val cam = CameraSmoother()
        val (zMin, zMax) = if (julia) Autopilot.JULIA_HOME_Z to Autopilot.JULIA_MAX_Z else 0.0 to Autopilot.MAX_Z
        var pz = ap.z; var pv = 0.0; var pAcc = 0.0
        var cz = ap.z; var cv = 0.0; var cAcc = 0.0
        var maxLagZ = 0.0; var maxLagW = 0.0
        val dt = 0.1
        for (f in 0 until frames) {
            if (f % 5 == 0) {
                val r = if (julia) Probe.scan(ap.cx, ap.cy, ap.z, ap.angle, 384, jd.c) else Probe.scan(ap.cx, ap.cy, ap.z, ap.angle, 384)
                if (julia) jd.onProbe(r) else ap.onProbe(r)
            }
            if (julia) jd.step(dt) else ap.step(dt)
            cam.step(dt, ap.cx, ap.cy, ap.z, zMin, zMax)
            assertTrue(cam.z in zMin..zMax)
            val v = (ap.z - pz) / dt; if (f > 1) pAcc = maxOf(pAcc, abs(v - pv)); pv = v; pz = ap.z
            val w = (cam.z - cz) / dt; if (f > 1) cAcc = maxOf(cAcc, abs(w - cv)); cv = w; cz = cam.z
            maxLagZ = maxOf(maxLagZ, abs(cam.z - ap.z))
            maxLagW = maxOf(maxLagW, hypot(cam.x - ap.cx, cam.y - ap.cy) / (3.0 * 2.0.pow(-cam.z)))
        }
        println("${if (julia) "julia" else "mandel"}: max zoom-velocity step per frame pilot=%.3f smoothed=%.3f oct/s; lag max z=%.2f oct, centre=%.2f widths".format(pAcc, cAcc, maxLagZ, maxLagW))
        assertTrue("smoothing cuts the biggest zoom-velocity step at least 3x", cAcc * 3 < pAcc)
        assertTrue("zoom lag under 0.6 octave", maxLagZ < 0.6)
        assertTrue("centre lag under half the view", maxLagW < 0.5)
    }
}
