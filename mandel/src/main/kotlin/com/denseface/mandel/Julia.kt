package com.denseface.mandel

import java.util.Random
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** How a Julia set J(c) looks at the standard framing (whole set, width [JuliaProbe.WIDTH]). */
class JuliaScore(
    /** Fraction of probe cells that never escaped (black). */
    val interiorFrac: Double,
    /** Fraction of cells that escaped within one cell of the set: how much of the view is filament. */
    val nearFrac: Double,
)

/**
 * Plain double-precision Julia probes; pure Kotlin so the soak test can run them.
 *
 * What makes a Julia set worth looking at (magic-todo 00mm, prototype in docs/mandelbrot.md "Julia"):
 * c just outside the Mandelbrot set's boundary. Deep inside M, J(c) is a black blob with a smooth-ish
 * edge; far outside it is sparse dust; right at the edge it is spirals and filaments with slow escape,
 * which the escape-speed palette turns into colour. [JuliaScore.nearFrac] measures exactly that.
 */
object JuliaProbe {
    const val GRID = 24
    const val WIDTH = 3.2
    const val BAIL2 = 1e6
    /** Waypoints must score at least this; calibrated on a contact sheet (colourful sets 0.25..0.38, blobs/dust/plain dendrites 0.04..0.20). */
    const val GOOD = 0.24
    /** Every point along a glide must score at least this. */
    const val PATH_OK = 0.20

    fun scan(cr: Double, ci: Double, nMax: Int = 256): JuliaScore {
        val pitch = WIDTH / GRID
        var interior = 0
        var near = 0
        for (j in 0 until GRID) for (i in 0 until GRID) {
            val x0 = ((i + 0.5) / GRID - 0.5) * WIDTH
            val y0 = ((j + 0.5) / GRID - 0.5) * WIDTH
            var x = x0; var y = y0; var dx = 1.0; var dy = 0.0
            var n = 0
            var a = x * x + y * y
            while (n < nMax && a <= BAIL2) {
                // dz/dz0 = 2 z dz/dz0, then z = z^2 + c
                val ndx = 2 * (x * dx - y * dy)
                dy = 2 * (x * dy + y * dx); dx = ndx
                val nx = x * x - y * y + cr
                y = 2 * x * y + ci
                x = nx
                n++
                a = x * x + y * y
            }
            if (a > BAIL2) {
                val r = sqrt(a)
                if (r * ln(r) / hypot(dx, dy) < pitch) near++
            } else interior++
        }
        val cells = (GRID * GRID).toDouble()
        return JuliaScore(interior / cells, near / cells)
    }

    /**
     * How the point [zr] + i[zi] of the picture moves as c changes (magic-todo jd8q): dz0/dc that keeps z_n
     * fixed, n = the step its orbit leaves |z| = 4 (or [nMax]): -(dz_n/dc) / (dz_n/dz0). Shifting the view by
     * this times dc keeps a zoomed view on the same piece of J(c), so it morphs in place instead of sliding off.
     */
    fun follow(cr: Double, ci: Double, zr: Double, zi: Double, nMax: Int = 1000): DoubleArray {
        var x = zr; var y = zi
        var dr = 0.0; var di = 0.0   // dz/dc
        var er = 1.0; var ei = 0.0   // dz/dz0
        for (n in 0 until nMax) {
            val ndr = 2 * (x * dr - y * di) + 1
            di = 2 * (x * di + y * dr); dr = ndr
            val ner = 2 * (x * er - y * ei)
            ei = 2 * (x * ei + y * er); er = ner
            val nx = x * x - y * y + cr
            y = 2 * x * y + ci
            x = nx
            if (x * x + y * y > 16.0) break
        }
        val m = er * er + ei * ei
        if (!(m > 0) || m.isInfinite()) return doubleArrayOf(0.0, 0.0)
        // -(d / e)
        return doubleArrayOf(-(dr * er + di * ei) / m, -(di * er - dr * ei) / m)
    }

    /** Distance estimate from c to the Mandelbrot set; 0 if c didn't escape within [nMax] (treated as inside). */
    fun mandelDist(cr: Double, ci: Double, nMax: Int = 512): Double {
        var x = 0.0; var y = 0.0; var dx = 0.0; var dy = 0.0
        for (n in 0 until nMax) {
            val ndx = 2 * (x * dx - y * dy) + 1
            dy = 2 * (x * dy + y * dx); dx = ndx
            val nx = x * x - y * y + cr
            y = 2 * x * y + ci
            x = nx
            val a = x * x + y * y
            if (a > 1e6) { val r = sqrt(a); return r * ln(r) / hypot(dx, dy) }
        }
        return 0.0
    }

    /** A c that is a fine place to be: outside M, close to it, and scoring [GOOD]. */
    fun good(cr: Double, ci: Double): Boolean {
        val d = mandelDist(cr, ci)
        return d > 0 && d <= MAX_DIST && scan(cr, ci).nearFrac >= GOOD
    }

    /** Waypoints no farther than this from M: farther out the sets thin to dust and go one colour. */
    const val MAX_DIST = 0.02
}

/**
 * Endless Julia morph (magic-todo 00mm): c glides between waypoints that walk along the outside of the
 * Mandelbrot set's boundary. Each waypoint, and points along the glide to it, must score as interesting
 * ([JuliaProbe]), so the face never sits on a blob or dust. The view is [JuliaDive]'s (since mandel 1.8).
 *
 * Threads: [step], [needsPlan], [offerPlan], [onScan] on one thread (the GL thread); [plan] is pure and
 * may run elsewhere (the probe thread) with its own Random.
 */
class JuliaPilot(seed: Long, var secPerOctave: Double = 2.0) {
    private val rnd = Random(seed)
    var cx: Double; private set
    var cy: Double; private set
    var t = 0.0; private set
    /** Waypoints reached so far. */
    var waypoints = 0; private set
    var onWaypoint: ((Double, Double) -> Unit)? = null

    private var ax = 0.0; private var ay = 0.0     // glide start
    private var bx = 0.0; private var by = 0.0     // glide end
    private var s = 1.0                            // progress 0..1
    private var dur = 1.0                          // glide length, s
    private var next: DoubleArray? = null          // planned waypoint after this glide
    private var planning = false
    private var heading = Double.NaN

    init {
        val k = SEEDS[rnd.nextInt(SEEDS.size)]
        val flip = rnd.nextBoolean()   // J(conj c) is J(c) mirrored: just as good
        cx = k[0]; cy = if (flip) -k[1] else k[1]
        ax = cx; ay = cy; bx = cx; by = cy
    }

    /**
     * c speed in complex units per second with the whole set in view: 0.01/s at the default 2 s setting
     * (a 0.04 hop takes ~4 s). mandel 1.7 had 0.004/s, which read as nearly still (jd8q).
     */
    val speed get() = BASE_SPEED / secPerOctave

    /** True when the next waypoint should be planned (call [plan] with [cx],[cy],[heading] and [offerPlan] the result). */
    fun needsPlan() = next == null && !planning

    fun planFrom(): DoubleArray { planning = true; return doubleArrayOf(bx, by, heading) }

    fun offerPlan(p: DoubleArray?) {
        planning = false
        next = p ?: fallback()
    }

    /** Advance [dt] seconds with c moving at [rate] times [speed] ([JuliaDive] slows it in deep views). */
    fun step(dt: Double, rate: Double = 1.0) {
        t += dt
        if (s >= 1.0) {
            val n = next ?: return   // hold here until the planner answers
            next = null
            waypoints++
            onWaypoint?.invoke(bx, by)
            if (n[0] != bx || n[1] != by) heading = atan2(n[1] - by, n[0] - bx)
            ax = bx; ay = by; bx = n[0]; by = n[1]
            dur = maxOf(2.0, hypot(bx - ax, by - ay) / speed)
            s = 0.0
        }
        s = minOf(1.0, s + dt * rate / dur)
        // smoothstep: linger on each waypoint, move fastest between them
        val e = s * s * (3 - 2 * s)
        cx = ax + (bx - ax) * e
        cy = ay + (by - ay) * e
    }

    private fun fallback(): DoubleArray {
        // Rare dead end: glide to a known-good seed (the path may cross a dull patch for a few seconds).
        val k = SEEDS[rnd.nextInt(SEEDS.size)]
        return doubleArrayOf(k[0], if (rnd.nextBoolean()) k[1] else -k[1])
    }

    companion object {
        const val BASE_SPEED = 0.02
        /** Known-good starting points (all score >= GOOD); conjugates are used too. */
        val SEEDS = arrayOf(
            doubleArrayOf(-0.8, 0.156), doubleArrayOf(0.285, 0.01), doubleArrayOf(-0.4, 0.6),
            doubleArrayOf(-0.70176, -0.3842), doubleArrayOf(-0.75, 0.11), doubleArrayOf(0.26, 0.0015),
        )

        /**
         * Next waypoint from c = ([x],[y]), preferring to keep going the way it was ([heading], NaN = any):
         * up to 8 candidates within a few times c's distance to M, each [JuliaProbe.good], whose straight
         * glide also stays outside M and scores [JuliaProbe.PATH_OK] at 1/4, 1/2, 3/4. Null if none.
         */
        fun plan(x: Double, y: Double, heading: Double, rnd: Random): DoubleArray? {
            val d = JuliaProbe.mandelDist(x, y)
            val reach = (8 * d).coerceIn(0.02, 0.2)
            var best: DoubleArray? = null
            var bestW = -1.0
            var found = 0
            for (tries in 0 until 60) {
                if (found >= 8) break
                val a = rnd.nextDouble() * 2 * PI
                val r = reach * sqrt(0.25 + 0.75 * rnd.nextDouble())
                val qx = x + r * cos(a); val qy = y + r * sin(a)
                val dq = JuliaProbe.mandelDist(qx, qy)
                if (dq <= 0 || dq > JuliaProbe.MAX_DIST) continue
                val sc = JuliaProbe.scan(qx, qy).nearFrac
                if (sc < JuliaProbe.GOOD) continue
                found++
                val pathOk = doubleArrayOf(0.25, 0.5, 0.75).all { f ->
                    val px = x + (qx - x) * f; val py = y + (qy - y) * f
                    JuliaProbe.mandelDist(px, py) > 0 && JuliaProbe.scan(px, py).nearFrac >= JuliaProbe.PATH_OK
                }
                if (!pathOk) continue
                val align = if (heading.isNaN()) 1.0 else (1 + cos(atan2(qy - y, qx - x) - heading)) / 2
                val w = sc * (0.3 + align)
                if (w > bestW) { bestW = w; best = doubleArrayOf(qx, qy) }
            }
            return best
        }
    }
}

/**
 * Julia background since mandel 1.8 (magic-todo jd8q): c morphs ([JuliaPilot]) while the view dives into
 * J(c) like the Mandelbrot autopilot ([Autopilot] with julia = true): from the whole set down to 2^12 and back
 * out, a different place each dive. mandel 1.7 only ever showed the whole set, which is small and mostly dim
 * on a round face. Two things make the two motions work together:
 * - c slows as the view deepens, by 2^(-z/2): a dc that is a gentle morph of the whole set throws a 2^12
 *   view to a different place entirely.
 * - the view follows the set ([JuliaProbe.follow]): as c moves, the centre and aim move with the piece of
 *   J(c) they were on, so a zoomed view morphs in place instead of drifting into empty space.
 * Not thread safe; [step] and [onProbe] on one thread, as for [Autopilot].
 */
class JuliaDive(seed: Long, secPerOctave: Double = 2.0) {
    val pilot = JuliaPilot(seed, secPerOctave)
    val view = Autopilot(seed xor 0x9E3779B9L, secPerOctave, julia = true)

    var secPerOctave = secPerOctave
        set(v) { field = v; pilot.secPerOctave = v; view.secPerOctave = v }

    val c get() = doubleArrayOf(pilot.cx, pilot.cy)

    /** c's speed factor at the current depth. */
    fun rate() = 2.0.pow(-maxOf(0.0, view.z) / 2)

    fun onProbe(r: ProbeResult) = view.onProbe(r)

    fun step(dt: Double) {
        val cr = pilot.cx; val ci = pilot.cy
        pilot.step(dt, rate())
        val dcr = pilot.cx - cr; val dci = pilot.cy - ci
        // whole-set views stay centred on 0; following fades in from z = 1 to 3
        val k = ((view.z - 1.0) / 2.0).coerceIn(0.0, 1.0)
        if (k > 0 && (dcr != 0.0 || dci != 0.0)) {
            val w = view.width
            val lim = FOLLOW_MAX * w * dt
            fun mv(zr: Double, zi: Double): DoubleArray {
                // The estimate blows up near the critical point's preimages (spiral centres, just what the
                // autopilot aims at), so take the middle of five nearby estimates by size.
                val f = FOLLOW_PTS.map { (u, v) -> JuliaProbe.follow(cr, ci, zr + u * w, zi + v * w) }
                    .sortedBy { hypot(it[0], it[1]) }[2]
                var mx = (f[0] * dcr - f[1] * dci) * k
                var my = (f[0] * dci + f[1] * dcr) * k
                val m = hypot(mx, my)
                if (m > lim) { mx *= lim / m; my *= lim / m }
                return doubleArrayOf(mx, my)
            }
            val a = mv(view.cx, view.cy)
            val b = view.aim?.let { mv(it[0], it[1]) } ?: a
            view.shift(a[0], a[1], b[0], b[1])
        }
        view.step(dt)
    }

    companion object {
        /** Follow moves the view at most this many view widths per second; beyond it the probe re-aims. */
        const val FOLLOW_MAX = 0.5
        private val FOLLOW_PTS = listOf(0.0 to 0.0, 0.08 to 0.0, -0.08 to 0.0, 0.0 to 0.08, 0.0 to -0.08)
    }
}
