package com.denseface.mandel


/**
 * Frame hand-off between the render loop and the face's fetches (mandel 1.9, magic-todo 182w).
 *
 * Up to 1.8 every fetch took the newest frame. A fetch lands ~250 ms after the request that caused it, and
 * the frame being rendered then finishes 26-69 ms into its 100 ms slot, so fetch times straddle frame
 * completions: some fetches got the same frame as the last one (a held frame) and the next skipped one (a
 * double step). That is the stutter. [fifo] hands out frames in render order instead, one new frame per
 * fetch, so every displayed step is one 100 ms step of the dive. Frames are still rendered live, one tick at
 * a time, just up to [MAX] ahead of the fetch that shows them (~0.3 s at steady state). Not a loop: nothing
 * is replayed, and the queue empties on every stop.
 *
 * Thread safe: [push] on the GL thread, [take] on binder threads.
 */
class FrameQueue<T : Any>(var fifo: Boolean = true) {
    private class Frame<T>(val bmp: T, val seq: Int, val at: Long)

    private val q = ArrayDeque<Frame<T>>()
    private var served: Frame<T>? = null
    private var seq = 0
    private var lastTake = 0L
    private val st = FetchStats()

    @Synchronized fun size() = q.size

    @Synchronized fun push(bmp: T, now: Long) {
        val f = Frame(bmp, ++seq, now)
        if (!fifo) q.clear()
        q.addLast(f)
        // a stalled consumer: drop the oldest (the engine stops rendering at MAX, so this is a safety net)
        while (q.size > MAX + 1) q.removeFirst()
        if (q.size > st.maxDepth) st.maxDepth = q.size
    }

    /** The frame to show now: the oldest unshown one (fifo) or the newest (latest), else the last one shown again. */
    @Synchronized fun take(now: Long): T? {
        val next = if (fifo) q.removeFirstOrNull() else q.lastOrNull()?.also { q.clear() }
        val prev = served
        val f = next ?: prev ?: return null
        if (prev != null && lastTake > 0) {
            st.gaps.add((now - lastTake).toInt())
            when (f.seq - prev.seq) {
                0 -> st.dups++
                1 -> {}
                else -> st.skips += f.seq - prev.seq - 1
            }
        }
        st.ageSum += now - f.at; st.taken++
        served = f
        lastTake = now
        return f.bmp
    }

    /** Engine stopped: drop queued frames (the next start renders fresh ones). The last shown frame stays. */
    @Synchronized fun clear() { q.clear(); lastTake = 0L }

    /** Stats since the last call, for the 5 s log line, then reset. */
    @Synchronized fun stats(): String {
        val g = st.gaps.sorted()
        fun pct(p: Double) = if (g.isEmpty()) 0 else g[minOf(g.size - 1, (p * g.size).toInt())]
        val s = "pacing=%s gap p50/p90/max=%d/%d/%d dup=%d skip=%d ageMs=%.0f depth=%d".format(
            if (fifo) "fifo" else "latest", pct(0.5), pct(0.9), g.lastOrNull() ?: 0, st.dups, st.skips,
            if (st.taken > 0) st.ageSum.toDouble() / st.taken else 0.0, st.maxDepth)
        st.reset(q.size)
        return s
    }

    /** Counters of the current stats window, for tests. */
    @Synchronized fun counts() = intArrayOf(st.dups, st.skips, st.taken)

    private class FetchStats {
        val gaps = ArrayList<Int>()
        var dups = 0
        var skips = 0
        var ageSum = 0L
        var taken = 0
        var maxDepth = 0
        fun reset(depth: Int) { gaps.clear(); dups = 0; skips = 0; ageSum = 0; taken = 0; maxDepth = depth }
    }

    companion object {
        /**
         * Frames the engine may have rendered but not yet handed out. The request-to-fetch round trip is
         * ~250 ms, so ~3 frames are in flight at 10/s; fewer would throttle the frame rate.
         */
        const val MAX = 4
    }
}

/**
 * Smooths the camera the autopilot drives (mandel 1.9, magic-todo 182w). The pilot changes velocity in one
 * frame: the zoom flips from +0.5 to -1 or -2 octaves/s at the end of a dive and back at the bottom of the
 * zoom-out, the pan turns when the aim changes, the pan and zoom-out speeds jump when a probe sees a mostly
 * black view, and the Julia follow nudges the centre. Rendering a critically damped follower of the pilot's
 * camera ([SMOOTH_S]) turns each of those into a ~0.5 s ease; the pilot itself (and its soak tests) is
 * unchanged, and probes still look at the pilot's view. Not thread safe (GL thread).
 */
class CameraSmoother(private val smoothS: Double = SMOOTH_S) {
    var x = 0.0; private set
    var y = 0.0; private set
    var z = 0.0; private set
    private var vx = 0.0
    private var vy = 0.0
    private var vz = 0.0
    private var init = false

    fun reset() { init = false }

    /** Advance [dt] s toward the pilot's camera, z kept within [zMin, zMax] (the pilot's own depth limits). */
    fun step(dt: Double, tx: Double, ty: Double, tz: Double, zMin: Double, zMax: Double) {
        if (!init || dt <= 0) {
            if (!init) { x = tx; y = ty; z = tz; vx = 0.0; vy = 0.0; vz = 0.0; init = true }
            return
        }
        // Pan is smoothed in view widths of the pilot's zoom, so the follower's lag is the same share of the
        // view at every depth (and stays exact in double at 2^40, where the centre is ~1 and the width 1e-12).
        val w = 3.0 * Math.pow(2.0, -tz)
        val px = damp(x, tx, vx / w, dt, w); x = px[0]; vx = px[1]
        val py = damp(y, ty, vy / w, dt, w); y = py[0]; vy = py[1]
        val pz = damp(z, tz, vz, dt, 1.0); z = pz[0].coerceIn(zMin, zMax); vz = pz[1]
    }

    /** One critically damped step (Game Programming Gems 4, 1.10), in units of [unit]; returns value and velocity. */
    private fun damp(cur: Double, target: Double, vUnits: Double, dt: Double, unit: Double): DoubleArray {
        val omega = 2.0 / smoothS
        val k = omega * dt
        val e = 1.0 / (1.0 + k + 0.48 * k * k + 0.235 * k * k * k)
        val change = (cur - target) / unit
        val temp = (vUnits + omega * change) * dt
        val v = (vUnits - omega * temp) * e
        val out = (change + temp) * e
        return doubleArrayOf(target + out * unit, v * unit)
    }

    companion object {
        /** Smooth time: the follower trails a steady motion by about this long. */
        const val SMOOTH_S = 0.3
    }
}
