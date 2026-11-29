package com.denseface.mandel

import android.os.SystemClock

/**
 * Adapts the work per frame to the GPU, judged on the 2 s average frame time.
 *
 * Iteration cap N_max: average > [hiMs] -> x0.8 (floor [MIN]), < [loMs] -> x1.25 (ceiling [MAX]).
 *
 * Render scale (only with [scales], the full-screen viewer): resolution gives way before iterations,
 * because a soft frame looks better than a wrong one and a dropped one. Over [budgetMs] x 0.9 it drops
 * to the largest scale predicted to fit (cost ~ pixels ~ scale^2); N_max only drops once the scale is
 * at its lowest. Under budget it steps the scale back up one level at a time when that is predicted to
 * stay under budget x 0.8, and N_max only climbs again at full scale.
 */
class Governor(
    var nMax: Int = 384,
    private val loMs: Double = 25.0,
    private val hiMs: Double = 50.0,
    private val budgetMs: Double = Double.MAX_VALUE,
    private val scales: DoubleArray = doubleArrayOf(1.0),
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private var sum = 0.0
    private var cnt = 0
    private var since = clock()
    private var level = 0
    var avgMs = 0.0; private set
    /** Fraction of the target's width and height to render at; 1.0 = native. */
    val scale get() = scales[level]

    fun add(ms: Double) {
        sum += ms; cnt++
        val now = clock()
        if (now - since < 2000) return
        avgMs = sum / cnt
        sum = 0.0; cnt = 0; since = now
        if (avgMs > budgetMs * 0.9 && level < scales.size - 1) {
            var l = level + 1
            while (l < scales.size - 1 && predict(l) > budgetMs * 0.9) l++
            level = l
        } else if (level > 0 && avgMs <= budgetMs * 0.9) {
            if (predict(level - 1) < budgetMs * 0.8) level--
        } else if (avgMs > hiMs) nMax = maxOf(MIN, (nMax * 0.8).toInt())
        else if (avgMs < loMs) nMax = minOf(MAX, (nMax * 1.25).toInt())
    }

    private fun predict(l: Int) = avgMs * (scales[l] / scale) * (scales[l] / scale)

    companion object {
        const val MIN = 128
        const val MAX = 768
        /** Viewer render scales: 1.0 down to 0.6 (480 px -> 288 px, about the face's 300). */
        val VIEWER_SCALES = doubleArrayOf(1.0, 0.9, 0.8, 0.7, 0.6)

        /** Smallest face render size: the fixed size of mandel 1.0-1.5, so the worst case is the old cost. */
        const val FACE_MIN_PX = 300

        /**
         * Face render scales for a [size] px display: native down to [FACE_MIN_PX] in three equal pixel
         * steps (480 px: 480, 420, 360, 300). A display at or under [FACE_MIN_PX] gets native only.
         */
        fun faceScales(size: Int): DoubleArray =
            if (size <= FACE_MIN_PX) doubleArrayOf(1.0)
            else DoubleArray(4) { 1.0 - it * (1.0 - FACE_MIN_PX.toDouble() / size) / 3 }

        /**
         * Face GPU budget per frame (render + readback), of the 100 ms a 10 fps frame has. The old fixed
         * 300 px face ran 35-48 ms on the large watch (docs/mandelbrot.md); this lets it spend up to about
         * 1.5x that on resolution, and leaves 25 ms for the CPU side (Bitmap copy, update request).
         */
        const val FACE_BUDGET_MS = 75.0

        /** The face's governor for a [size] px display: resolution first, then iterations, as the viewer. */
        fun face(size: Int, clock: () -> Long = { SystemClock.elapsedRealtime() }) = Governor(
            384, loMs = FACE_BUDGET_MS * 0.4, hiMs = FACE_BUDGET_MS * 0.8,
            budgetMs = FACE_BUDGET_MS, scales = faceScales(size), clock = clock,
        )
    }
}
