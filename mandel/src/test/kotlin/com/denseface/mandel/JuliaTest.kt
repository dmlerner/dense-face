package com.denseface.mandel

import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.hypot

class JuliaTest {
    /** Calibration from the 00mm contact sheet: colourful sets pass, blobs, dust and plain dendrites don't. */
    @Test
    fun scoreSeparatesInterestingFromDull() {
        for (k in JuliaPilot.SEEDS) {
            val s = JuliaProbe.scan(k[0], k[1]).nearFrac
            assertTrue("seed ${k.toList()} near=$s", s >= JuliaProbe.GOOD)
            assertTrue("seed ${k.toList()} outside M", JuliaProbe.mandelDist(k[0], k[1]) > 0)
        }
        for ((x, y) in listOf(0.0 to 0.0, -0.2 to 0.0, 0.1 to 0.1, -0.75 to 0.0, 0.5 to 0.5, -2.0 to 0.5, -1.75 to 0.0, 0.0 to 1.0)) {
            val s = JuliaProbe.scan(x, y).nearFrac
            assertTrue("dull ($x, $y) near=$s", s < JuliaProbe.PATH_OK + 0.001)
        }
    }

    /** 2 h simulated at 10 fps, planning synchronously whenever the pilot asks. */
    @Test
    fun soak() {
        val jp = JuliaPilot(4242L)
        val rnd = Random(7L)
        val points = ArrayList<DoubleArray>()
        jp.onWaypoint = { x, y -> points.add(doubleArrayOf(x, y)) }
        var fallbacks = 0
        var samples = 0; var dull = 0
        var dullStart = -1.0; var worstDull = 0.0
        var minW = 1e9; var maxW = -1e9
        val frames = 2 * 3600 * 10
        for (f in 0 until frames) {
            if (jp.needsPlan()) {
                val from = jp.planFrom()
                val p = JuliaPilot.plan(from[0], from[1], from[2], rnd)
                if (p == null) fallbacks++
                jp.offerPlan(p)
            }
            if (f % 5 == 0) {
                val r = JuliaProbe.scan(jp.cx, jp.cy)
                jp.onScan(r)
                samples++
                if (r.nearFrac < JuliaProbe.PATH_OK) {
                    dull++
                    if (dullStart < 0) dullStart = jp.t
                    worstDull = maxOf(worstDull, jp.t - dullStart)
                } else dullStart = -1.0
            }
            jp.step(0.1)
            assertTrue("c bounded", hypot(jp.cx, jp.cy) < 2.0)
            if (f > 100) { minW = minOf(minW, jp.width); maxW = maxOf(maxW, jp.width) }
        }
        var minX = 9.0; var maxX = -9.0; var minY = 9.0; var maxY = -9.0
        for (p in points) { minX = minOf(minX, p[0]); maxX = maxOf(maxX, p[0]); minY = minOf(minY, p[1]); maxY = maxOf(maxY, p[1]) }
        println("julia soak: waypoints=${points.size} fallbacks=$fallbacks dull=${dull * 100.0 / samples}% worst dull stretch=${worstDull}s c box=[$minX,$maxX]x[$minY,$maxY] width=[$minW,$maxW]")
        assertTrue("waypoints ${points.size}", points.size > 200)
        assertTrue("dull ${dull * 100.0 / samples}%", dull <= 0.02 * samples)
        assertTrue("dull stretch $worstDull s", worstDull <= 10.0)
        assertTrue("explores: c box", (maxX - minX) + (maxY - minY) > 0.3)
        assertTrue("width", minW >= JuliaPilot.MIN_WIDTH - 1e-9 && maxW <= JuliaProbe.WIDTH + 1e-9)
    }
}
