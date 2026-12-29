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

    /** 2 h simulated at 10 fps, planning synchronously whenever the pilot asks: c alone, at full speed. */
    @Test
    fun soak() {
        val jp = JuliaPilot(4242L)
        val rnd = Random(7L)
        val points = ArrayList<DoubleArray>()
        jp.onWaypoint = { x, y -> points.add(doubleArrayOf(x, y)) }
        var fallbacks = 0
        var samples = 0; var dull = 0
        var dullStart = -1.0; var worstDull = 0.0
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
                samples++
                if (r.nearFrac < JuliaProbe.PATH_OK) {
                    dull++
                    if (dullStart < 0) dullStart = jp.t
                    worstDull = maxOf(worstDull, jp.t - dullStart)
                } else dullStart = -1.0
            }
            jp.step(0.1)
            assertTrue("c bounded", hypot(jp.cx, jp.cy) < 2.0)
        }
        var minX = 9.0; var maxX = -9.0; var minY = 9.0; var maxY = -9.0
        for (p in points) { minX = minOf(minX, p[0]); maxX = maxOf(maxX, p[0]); minY = minOf(minY, p[1]); maxY = maxOf(maxY, p[1]) }
        println("julia soak: waypoints=${points.size} fallbacks=$fallbacks dull=${dull * 100.0 / samples}% worst dull stretch=${worstDull}s c box=[$minX,$maxX]x[$minY,$maxY]")
        assertTrue("waypoints ${points.size}", points.size > 200)
        assertTrue("dull ${dull * 100.0 / samples}%", dull <= 0.02 * samples)
        assertTrue("dull stretch $worstDull s", worstDull <= 10.0)
        assertTrue("explores: c box", (maxX - minX) + (maxY - minY) > 0.3)
    }

    /**
     * mandel 1.8 (jd8q): 2 h of the Julia dive at 10 fps, probing every 0.5 s like the engine. It must dive
     * (many dives, some to 2^10+), keep c moving, and keep zoomed views on the set: no stretch over 4.5 s
     * below 5% boundary or over 50% black, as the Mandelbrot soak checks.
     */
    @Test
    fun diveSoak() {
        val jd = JuliaDive(99L)
        val rnd = Random(3L)
        val ends = ArrayList<DoubleArray>()
        jd.view.onDiveEnd = { x, y, z -> ends.add(doubleArrayOf(x, y, z)) }
        var dullStart = -1.0; var worstDull = 0.0
        var samples = 0; var dull = 0; var deepSamples = 0
        var cPath = 0.0
        var zSum = 0.0
        // JULIA_TRACE=<file>: one line per second, "t cr ci cx cy z angle", for rendering a strip on the desktop
        val trace = System.getenv("JULIA_TRACE")?.let { java.io.File(it).printWriter() }
        val frames = 2 * 3600 * 10
        for (f in 0 until frames) {
            if (trace != null && f % 10 == 0) jd.view.let { trace.println("${it.t} ${jd.c[0]} ${jd.c[1]} ${it.cx} ${it.cy} ${it.z} ${it.angle}") }
            if (jd.pilot.needsPlan()) {
                val from = jd.pilot.planFrom()
                jd.pilot.offerPlan(JuliaPilot.plan(from[0], from[1], from[2], rnd))
            }
            val v = jd.view
            if (f % 5 == 0) {
                val r = Probe.scan(v.cx, v.cy, v.z, v.angle, 384, jd.c)
                jd.onProbe(r)
                samples++
                zSum += v.z
                if (v.z > 3) {
                    deepSamples++
                    val bad = r.boundaryFrac < 0.05 || r.interiorFrac > 0.5
                    if (bad) {
                        dull++
                        if (dullStart < 0) dullStart = v.t
                        worstDull = maxOf(worstDull, v.t - dullStart)
                    } else dullStart = -1.0
                } else dullStart = -1.0
            }
            val c0 = jd.c
            jd.step(0.1)
            cPath += hypot(jd.c[0] - c0[0], jd.c[1] - c0[1])
            assertTrue("z in range ${v.z}", v.z >= Autopilot.JULIA_HOME_Z - 1e-9 && v.z <= Autopilot.JULIA_MAX_Z + 1e-9)
            assertTrue("view bounded", hypot(v.cx, v.cy) < 2.0)
        }
        trace?.close()
        val deep = ends.count { it[2] >= 10.0 }
        println("julia dive soak: dives=${ends.size} deep(>=10)=$deep mean z=${zSum / samples} zoomed samples=$deepSamples dull=${dull * 100.0 / maxOf(1, deepSamples)}% worst dull stretch=${worstDull}s c path=$cPath")
        assertTrue("dives ${ends.size}", ends.size > 100)
        assertTrue("deep dives $deep", deep > 10)
        assertTrue("dull stretch $worstDull s", worstDull <= 4.5)
        assertTrue("c moves: path $cPath", cPath > 5.0)
    }
}
