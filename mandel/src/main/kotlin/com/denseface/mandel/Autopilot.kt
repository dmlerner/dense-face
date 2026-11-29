package com.denseface.mandel

import java.util.Random
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow

/** Endless dive: aim at filament-rich blocks found by [Probe], zoom in, zoom back out, repeat. Not thread safe. */
class Autopilot(seed: Long, var secPerOctave: Double = 2.0) {
    enum class Phase { IN, OUT }

    private val rnd = Random(seed)
    var cx = HOME_X; private set
    var cy = HOME_Y; private set
    var z = 0.0; private set
    var angle = 0.0; private set
    var phase = Phase.IN; private set
    var t = 0.0; private set
    var onDiveEnd: ((Double, Double, Double) -> Unit)? = null

    private var hasAim = false
    private var ax = 0.0
    private var ay = 0.0
    private var aimT = -1e9
    private var lastScoreT = 0.0
    private var lastGoodT = 0.0   // last probe that wasn't mostly black
    private var maxZ = pickDepth(0.0)
    private var outTarget = 0.0

    val width get() = 3.0 * 2.0.pow(-z)

    private fun pickDepth(from: Double) = min(MAX_Z, maxOf(10.0 + rnd.nextDouble() * 30.0, from + 5.0))

    private var interior = 0.0
    private var boundary = 1.0

    fun onProbe(r: ProbeResult) {
        interior = r.interiorFrac
        boundary = r.boundaryFrac
        if (phase == Phase.IN && interior <= (if (z < 5.0) 0.6 else 0.3)) lastGoodT = t
        if (phase != Phase.IN || r.cands.isEmpty()) return
        lastScoreT = t
        if (hasAim && t - aimT < 2.0) return
        // weighted toward the centre of the view
        val w = r.cands.map { it.score * maxOf(0.2, 1.5 - it.dist / 0.25) }
        var pick = rnd.nextDouble() * w.sum()
        var idx = 0
        while (idx < w.size - 1 && pick > w[idx]) { pick -= w[idx]; idx++ }
        ax = r.cands[idx].x; ay = r.cands[idx].y
        hasAim = true
        aimT = t
    }

    fun step(dt: Double) {
        t += dt
        angle += 2 * PI * dt / 200.0
        if (phase == Phase.IN) {
            val dz = dt / secPerOctave
            z += dz
            if (hasAim) {
                val f = 2.0.pow(-dz)
                cx = ax + (cx - ax) * f
                cy = ay + (cy - ay) * f
                val dist = hypot(ax - cx, ay - cy)
                if (dist > 0) {
                    // pan 15% of the view per second, 4x that while a lot of the view is black
                    val mv = min(dist, (if (interior > 0.25) 0.6 else 0.15) * width * dt)
                    cx += (ax - cx) / dist * mv
                    cy += (ay - cy) / dist * mv
                }
            }
            // give up when nothing is worth aiming at (1.5 s) or the view stays mostly black (1 s)
            if (z >= maxZ || t - lastScoreT > 1.5 || t - lastGoodT > 1.0) endDive()
        } else {
            // out at 2x the dive speed, 4x while the view is mostly black or empty
            z -= (if (interior > 0.6 || boundary < 0.03) 4 else 2) * dt / secPerOctave
            if (z < 8.0) {
                val dist = hypot(HOME_X - cx, HOME_Y - cy)
                if (dist > 0) {
                    val mv = min(dist, 1.0 * width * dt)
                    cx += (HOME_X - cx) / dist * mv
                    cy += (HOME_Y - cy) / dist * mv
                }
            }
            if (z <= outTarget) {
                z = outTarget
                phase = Phase.IN
                hasAim = false
                lastScoreT = t
                lastGoodT = t
                maxZ = pickDepth(z)
            }
        }
    }

    private fun endDive() {
        onDiveEnd?.invoke(cx, cy, z)
        phase = Phase.OUT
        hasAim = false
        outTarget = if (z <= 5.0 || rnd.nextInt(4) == 0) 0.0 else maxOf(0.0, z - (5.0 + rnd.nextDouble() * (z - 5.0)))
    }

    companion object {
        const val HOME_X = -0.75
        const val HOME_Y = 0.1
        const val MAX_Z = 40.0
    }
}
