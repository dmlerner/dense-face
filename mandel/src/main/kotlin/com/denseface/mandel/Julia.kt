package com.denseface.mandel

import java.util.Random
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.sin
import kotlin.math.sqrt

/** How a Julia set J(c) looks at the standard framing (whole set, width [JuliaProbe.WIDTH]). */
class JuliaScore(
    /** Fraction of probe cells that never escaped (black). */
    val interiorFrac: Double,
    /** Fraction of cells that escaped within one cell of the set: how much of the view is filament. */
    val nearFrac: Double,
    /** Radius (complex units) of the farthest near-or-interior cell inside the disc, for framing. */
    val fitRadius: Double,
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
        var fit = 0.0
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
            val r0 = hypot(x0, y0)
            var onSet = false
            if (a > BAIL2) {
                val r = sqrt(a)
                if (r * ln(r) / hypot(dx, dy) < pitch) { near++; onSet = true }
            } else { interior++; onSet = true }
            if (onSet && r0 <= WIDTH / 2) fit = maxOf(fit, r0 + pitch)
        }
        val cells = (GRID * GRID).toDouble()
        return JuliaScore(interior / cells, near / cells, fit)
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
 * Endless Julia morph (magic-todo 00mm). The view is the whole set J(c), centred on 0 (every Julia set is
 * symmetric about it), fitted to the disc and slowly turning; c glides between waypoints that walk along
 * the outside of the Mandelbrot set's boundary. Each waypoint, and points along the glide to it, must
 * score as interesting ([JuliaProbe]), so the face never sits on a blob or dust.
 *
 * Threads: [step], [needsPlan], [offerPlan], [onScan] on one thread (the GL thread); [plan] is pure and
 * may run elsewhere (the probe thread) with its own Random.
 */
class JuliaPilot(seed: Long, var secPerOctave: Double = 2.0) {
    private val rnd = Random(seed)
    var cx: Double; private set
    var cy: Double; private set
    var angle = 0.0; private set
    var t = 0.0; private set
    /** View width in complex units (the disc's diameter). */
    var width = JuliaProbe.WIDTH; private set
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
    private var targetWidth = JuliaProbe.WIDTH

    init {
        val k = SEEDS[rnd.nextInt(SEEDS.size)]
        val flip = rnd.nextBoolean()   // J(conj c) is J(c) mirrored: just as good
        cx = k[0]; cy = if (flip) -k[1] else k[1]
        ax = cx; ay = cy; bx = cx; by = cy
    }

    /** c speed in complex units per second: 0.004/s at the default 2 s setting (a 0.04 hop takes ~10 s). */
    val speed get() = 0.008 / secPerOctave

    /** Zoom, in the same units as [Autopilot.z], so the renderer frames it the same way. */
    val z get() = log2(3.0 / width)

    /** True when the next waypoint should be planned (call [plan] with [cx],[cy],[heading] and [offerPlan] the result). */
    fun needsPlan() = next == null && !planning

    fun planFrom(): DoubleArray { planning = true; return doubleArrayOf(bx, by, heading) }

    fun offerPlan(p: DoubleArray?) {
        planning = false
        next = p ?: fallback()
    }

    /** Framing: ease the width toward the set's extent. */
    fun onScan(r: JuliaScore) {
        targetWidth = (2 * r.fitRadius / 0.92).coerceIn(MIN_WIDTH, JuliaProbe.WIDTH)
    }

    fun step(dt: Double) {
        t += dt
        angle += 2 * PI * dt / 200.0
        width += (targetWidth - width) * minOf(1.0, dt / 3.0)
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
        s = minOf(1.0, s + dt / dur)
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
        const val MIN_WIDTH = 1.6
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
