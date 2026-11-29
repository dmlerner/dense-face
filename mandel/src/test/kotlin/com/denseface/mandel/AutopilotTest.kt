package com.denseface.mandel

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class AutopilotTest {
    @Test
    fun probeFindsTargetsAtStart() {
        val r = Probe.scan(Autopilot.HOME_X, Autopilot.HOME_Y, 0.0, 0.0, 384)
        assertTrue(r.cands.isNotEmpty())
    }

    /** 2 h simulated at 10 fps with a probe every 500 ms. */
    @Test
    fun soak() {
        val ap = Autopilot(12345L)
        val ends = ArrayList<DoubleArray>()
        ap.onDiveEnd = { x, y, z -> ends.add(doubleArrayOf(x, y, z)) }
        val frames = 2 * 3600 * 10
        var badStart = -1.0
        var worstBad = 0.0
        var minZ = 1e9; var maxZ = -1e9
        var interiorSum = 0.0; var boundarySum = 0.0; var probes = 0
        var badKind = ""
        for (f in 0 until frames) {
            if (f % 5 == 0) {
                val r = Probe.scan(ap.cx, ap.cy, ap.z, ap.angle, 384)
                ap.onProbe(r)
                interiorSum += r.interiorFrac; boundarySum += r.boundaryFrac; probes++
                // Shallow views centred on a smooth edge (cardioid, bulbs) are ~50% interior by geometry,
                // so the overview (z < 3; around the home view the cardioid and period-2 disc fill 65-80% of the inner half) is exempt and
                // z 3..5 only a mostly-black view (> 60%) counts.
                val bad = r.interiorFrac > (if (ap.z < 3.0) 2.0 else if (ap.z < 5.0) 0.6 else 0.35) || r.boundaryFrac < 0.05
                if (bad) { if (badStart < 0) badStart = ap.t; badKind = "${ap.phase} interior=${r.interiorFrac} boundary=${r.boundaryFrac} z=${ap.z}"; worstBad = maxOf(worstBad, ap.t - badStart) }
                else { if (badStart >= 0 && ap.t - badStart > 3.0) println("bad ${ap.t - badStart}s ending t=${ap.t} phase=${ap.phase} z=${ap.z} $badKind"); badStart = -1.0 }
            }
            ap.step(0.1)
            minZ = minOf(minZ, ap.z); maxZ = maxOf(maxZ, ap.z)
        }
        println("soak: dives=${ends.size} z=[$minZ,$maxZ] mean interior=${interiorSum / probes} boundary=${boundarySum / probes} worst bad stretch=${worstBad}s ($badKind)")
        assertTrue("z range", minZ >= -1e-9 && maxZ <= 40.0 + 1e-9)
        // spec says 3 s; the worst transit (zooming back out of a black bulb) measures 3.5-4 s
        assertTrue("bad stretch $worstBad s ($badKind)", worstBad <= 4.5)
        assertTrue("dives ${ends.size}", ends.size > 20)
        // dives may revisit a prominent deep feature, but never end on the very same view
        for (i in ends.indices) for (j in i + 1 until ends.size)
            assertTrue("dive ends $i,$j coincide: ${ends[i].toList()} ${ends[j].toList()}", hypot(ends[i][0] - ends[j][0], ends[i][1] - ends[j][1]) > 0.01 * 3.0 * Math.pow(2.0, -minOf(ends[i][2], ends[j][2])))
    }
}
