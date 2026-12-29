package com.denseface.mandel

import java.util.Random
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.pow

/**
 * Endless dive: aim at filament-rich blocks found by [Probe], zoom in, zoom back out, repeat. Not thread safe.
 * With [julia] (mandel 1.8, magic-todo jd8q) it dives into a Julia set J(c) instead: home is the whole set
 * centred on 0 and dives stop at 2^[JULIA_MAX_Z] (float32 shader); [JuliaDive] moves c and calls [shift].
 */
class Autopilot(seed: Long, var secPerOctave: Double = 2.0, val julia: Boolean = false) {
    enum class Phase { IN, OUT }

    private val rnd = Random(seed)
    private val homeX = if (julia) 0.0 else HOME_X
    private val homeY = if (julia) 0.0 else HOME_Y
    private val homeZ = if (julia) JULIA_HOME_Z else 0.0
    var cx = homeX; private set
    var cy = homeY; private set
    var z = homeZ; private set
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
    private var maxZ = pickDepth(homeZ)
    private var outTarget = homeZ

    val width get() = 3.0 * 2.0.pow(-z)

    private fun pickDepth(from: Double) =
        if (julia) min(JULIA_MAX_Z, maxOf(JULIA_MIN_DEPTH + rnd.nextDouble() * (JULIA_MAX_Z - JULIA_MIN_DEPTH), from + 3.0))
        else min(MAX_Z, maxOf(10.0 + rnd.nextDouble() * 30.0, from + 5.0))

    /** The current aim point, or null. */
    val aim get() = if (hasAim) doubleArrayOf(ax, ay) else null

    /** Move the view (and the aim) with the set as c changes, so a zoomed view keeps its place on J(c). */
    fun shift(dx: Double, dy: Double, adx: Double, ady: Double) {
        cx += dx; cy += dy
        if (hasAim) { ax += adx; ay += ady }
    }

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
            val dz = min(dt / secPerOctave, maxZ - z)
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
            if (z < (if (julia) 3.0 else 8.0)) {
                val dist = hypot(homeX - cx, homeY - cy)
                if (dist > 0) {
                    val mv = min(dist, 1.0 * width * dt)
                    cx += (homeX - cx) / dist * mv
                    cy += (homeY - cy) / dist * mv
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
        outTarget = if (julia) {
            // all the way out (the whole set) one time in three, else back up 3..z octaves
            if (z <= 4.0 || rnd.nextInt(3) == 0) homeZ else maxOf(homeZ, z - (3.0 + rnd.nextDouble() * (z - 3.0)))
        } else if (z <= 5.0 || rnd.nextInt(4) == 0) 0.0 else maxOf(0.0, z - (5.0 + rnd.nextDouble() * (z - 5.0)))
    }

    companion object {
        const val HOME_X = -0.75
        const val HOME_Y = 0.1
        const val MAX_Z = 40.0
        /** Julia dives: float32 holds ~10 ulps per pixel at 2^12 on a 480 px disc; deeper would pixelate. */
        const val JULIA_MAX_Z = 12.0
        const val JULIA_MIN_DEPTH = 4.0
        /** The whole Julia set: a 3.2-wide disc (what mandel 1.7 framed). */
        val JULIA_HOME_Z = log2(3.0 / 3.2)
    }
}
