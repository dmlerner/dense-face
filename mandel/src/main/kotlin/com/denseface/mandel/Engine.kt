package com.denseface.mandel

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Surface
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Process singleton. While a slot is active and display 0 is ON it renders a frame every tick,
 * queues it ([FrameQueue]) and asks the system to re-fetch; otherwise it stops (and frees EGL after
 * [KEEP_GL_MS]). Since mandel 1.9 it renders a smoothed follower of the pilot's camera ([CameraSmoother]).
 * While [ViewerActivity] is showing, the same loop (same dive) draws straight to its surface instead
 * and the complication feed pauses on its last frame. Everything but [fetch] runs on the one
 * "mandel-gl" thread.
 */
object Engine {
    const val TAG = "LiveMandel"

    /** How the process is kept from being frozen while the face is on screen (docs: live-mandelbrot-plan.md). */
    enum class Freezer {
        /** A bound, empty NotificationListenerService (needs `cmd notification allow_listener`). */
        LISTENER,
        /** No listener; every fetch nudges the ticker so the loop restarts even if its timer was starved. */
        CHAIN,
    }

    val FREEZER = Freezer.LISTENER
    private const val BACKPRESSURE_MS = 400L
    private const val PROBE_EVERY_MS = 500L
    /** Keep EGL (compiled shader, governor state) this long after the display leaves ON, so a wake renders at once. */
    private const val KEEP_GL_MS = 10 * 60_000L

    private val frames = FrameQueue<Bitmap>()
    private val cam = CameraSmoother()
    private var camJulia: Boolean? = null
    private val fetched = AtomicInteger()

    private var inited = false
    private lateinit var app: Context
    private lateinit var h: Handler
    private lateinit var probeH: Handler
    private lateinit var dm: DisplayManager
    private val active = HashSet<Int>()
    private var running = false
    private var renderer: GlRenderer? = null

    private class Viewer(val surface: Surface, val w: Int, val h: Int)
    /** The full-screen viewer's surface while it is resumed; null = feed the complication. */
    private var viewer: Viewer? = null
    private val auto = Autopilot(System.nanoTime())
    /** Julia mode (Settings.julia, default since mandel 1.7): c morphs (planned on the probe thread) while the view dives (1.8). */
    private val jd = JuliaDive(System.nanoTime())
    private val jp get() = jd.pilot
    private val planRnd = java.util.Random(System.nanoTime() xor 0x5DEECE66DL)
    @Volatile private var planResult: DoubleArray? = null
    @Volatile private var planDone = false

    private var lastFetchAt = 0L
    private var renderedAt = 0L
    private var nextDue = 0L
    private var lastStepAt = 0L
    private var firstAfterStart = true
    private var startAt = 0L
    private var wakeRenderMs = -1L
    private var lateMax = 0L

    @Volatile private var probeBusy = false
    @Volatile private var probeResult: ProbeResult? = null
    private var lastProbeAt = 0L
    private var lastProbe: ProbeResult? = null

    private var rendered = 0
    private var held = 0
    private var reqMs = 0L
    private var totMs = 0L
    private var gpuSum = 0.0
    private var statsAt = 0L
    private var statsFetched = 0

    @Synchronized
    fun ensureStarted(ctx: Context) {
        if (inited) return
        inited = true
        app = ctx.applicationContext
        h = Handler(HandlerThread("mandel-gl").also { it.start() }.looper)
        probeH = Handler(HandlerThread("mandel-probe").also { it.start() }.looper)
        dm = app.getSystemService(DisplayManager::class.java)
        active.addAll(Settings.prefs(app).getStringSet("active", emptySet())!!.map { it.toInt() })
        // KeepAliveListener only matters in LISTENER mode; keep it out of the way otherwise.
        app.packageManager.setComponentEnabledSetting(
            ComponentName(app, KeepAliveListener::class.java),
            if (FREEZER == Freezer.LISTENER) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        // A new watch or a reinstall without this grant looks like "laggy": the process is frozen after
        // the first screen-off and the face keeps a stale frame (magic-todo xjyw, 2026-11-24).
        if (FREEZER == Freezer.LISTENER && !KeepAliveListener.granted(app))
            Log.w(TAG, "KeepAliveListener not granted: the background will freeze after screen-off. Run: ${KeepAliveListener.ADB_GRANT}")
        dm.registerDisplayListener(object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) { if (displayId == Display.DEFAULT_DISPLAY) evaluate() }
        }, h)
        evaluate()
    }

    fun activate(ctx: Context, id: Int) {
        ensureStarted(ctx)
        h.post { active.add(id); saveActive(); evaluate() }
    }

    fun deactivate(ctx: Context, id: Int) {
        ensureStarted(ctx)
        h.post { active.remove(id); saveActive(); evaluate() }
    }

    /** Called by SettingsActivity after a change. Off <-> on starts or stops the loop and refreshes the face. */
    fun settingsChanged(ctx: Context) {
        ensureStarted(ctx)
        h.post {
            evaluate()
            if (running) { h.removeCallbacks(tick); h.post(tick) }
            ComplicationDataSourceUpdateRequester.create(app, ComponentName(app, LiveMandelService::class.java)).requestUpdateAll()
        }
    }

    /** Background set to Off (magic-todo 93fr): the face gets plain black and nothing renders. */
    fun off(): Boolean = inited && Settings.off(app)

    /** The viewer is resumed and has a surface of this size; render there until [detachViewer]. */
    fun attachViewer(ctx: Context, surface: Surface, width: Int, height: Int) {
        ensureStarted(ctx)
        h.post { viewer = Viewer(surface, width, height); switched() }
    }

    /** Stop drawing to the viewer's surface. Blocks until EGL has let go of it (call from surfaceDestroyed). */
    fun detachViewer() {
        if (!inited) return
        val done = CountDownLatch(1)
        h.post { if (viewer != null) { viewer = null; switched() }; done.countDown() }
        done.await(2, TimeUnit.SECONDS)
    }

    /** Viewer came or went: drop the renderer (pbuffer and window never coexist, eglTerminate is shared) and re-tick. */
    private fun switched() {
        renderer?.release(); renderer = null
        frames.clear()   // frames queued before the viewer opened are stale once it closes
        evaluate()
        if (running) { h.removeCallbacks(tick); h.post(tick) }
    }

    fun fetch(): Bitmap? {
        fetched.incrementAndGet()
        val bmp = frames.take(SystemClock.elapsedRealtime())
        if (inited) h.post {
            lastFetchAt = SystemClock.elapsedRealtime()
            if (wakeRenderMs >= 0) {
                Log.i(TAG, "wake: first frame rendered %d ms after start, fetched %d ms after start".format(wakeRenderMs, lastFetchAt - startAt))
                wakeRenderMs = -1
            }
            if (FREEZER == Freezer.CHAIN && running && SystemClock.elapsedRealtime() >= nextDue) { h.removeCallbacks(tick); tick.run() }
        }
        return bmp
    }

    private fun saveActive() {
        Settings.prefs(app).edit().putStringSet("active", active.map { it.toString() }.toSet()).apply()
    }

    private fun evaluate() {
        if (Thread.currentThread() != h.looper.thread) { h.post { evaluate() }; return }
        val on = dm.getDisplay(Display.DEFAULT_DISPLAY)?.state == Display.STATE_ON
        val want = ((active.isNotEmpty() && !Settings.off(app)) || viewer != null) && on
        if (want && !running) {
            running = true
            firstAfterStart = true
            h.removeCallbacks(releaseIdle)
            startAt = SystemClock.elapsedRealtime(); wakeRenderMs = -1
            lastFetchAt = SystemClock.elapsedRealtime()
            lastStepAt = SystemClock.elapsedRealtime()
            statsAt = lastStepAt; rendered = 0; gpuSum = 0.0; statsFetched = fetched.get()
            Log.i(TAG, "start (slots=${active.size} viewer=${viewer != null} set=${Settings.set(app)})")
            h.post(tick)
        } else if (!want && running) {
            running = false
            h.removeCallbacks(tick)
            frames.clear()
            // Face: keep the GL context through ambient (no CPU or GPU use while idle) so the wake doesn't pay
            // for eglInitialize + shader compile and a fresh governor's 2-4 s of over-budget frames.
            if (viewer == null && Settings.keepGl(app)) h.postDelayed(releaseIdle, KEEP_GL_MS)
            else { renderer?.release(); renderer = null }
            Log.i(TAG, "stop (slots=${active.size} viewer=${viewer != null} displayOn=$on set=${Settings.set(app)})")
        }
    }

    private val releaseIdle = Runnable { if (!running) { renderer?.release(); renderer = null; Log.i(TAG, "GL released after idle") } }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.elapsedRealtime()
            // Backpressure: frames are pipelined (one fetch round trip is ~250 ms, so waiting for each
            // fetch would cap us at 4/s), but once nothing has been fetched for 400 ms, render at
            // most one frame per 400 ms until the consumer is back.
            val v = viewer
            if (v == null && now - lastFetchAt > BACKPRESSURE_MS && now - renderedAt < BACKPRESSURE_MS) { held++; h.postDelayed(this, 10); return }
            // and never more than FrameQueue.MAX frames ahead of the fetches that show them
            if (v == null && frames.size() >= FrameQueue.MAX) { held++; h.postDelayed(this, 10); return }
            if (nextDue > 0 && !firstAfterStart) lateMax = maxOf(lateMax, now - nextDue)
            frames.fifo = Settings.fifo(app)
            val rate = Settings.rate(app)
            val interval = if (v != null) Settings.viewerIntervalMs(rate) else Settings.intervalMs(rate)
            auto.secPerOctave = Settings.secPerOctave(app)
            jd.secPerOctave = auto.secPerOctave
            val julia = Settings.julia(app)
            try {
                if (renderer?.julia?.let { it != julia } == true) { renderer?.release(); renderer = null }
                val r = renderer ?: (if (v == null) GlRenderer(app, julia = julia) else GlRenderer(app, v.surface, v.w, v.h, julia)).also { renderer = it }
                if (julia) {
                    if (planDone) { planDone = false; jp.offerPlan(planResult) }
                    probeResult?.let { jd.onProbe(it); lastProbe = it; probeResult = null }
                } else probeResult?.let { auto.onProbe(it); lastProbe = it; probeResult = null }
                // advance the dive by the time since the last frame (capped, in 0.1 s steps)
                var dt = minOf((now - lastStepAt) / 1000.0, Settings.maxStep(rate))
                if (firstAfterStart) dt = minOf(dt, 0.1)
                val frameDt = dt
                while (dt > 1e-9) { val s = minOf(dt, 0.1); if (julia) jd.step(s) else auto.step(s); dt -= s }
                lastStepAt = now
                if (julia) maybeJuliaProbe(now, r.governor.nMax) else maybeProbe(now, r.governor.nMax)
                val jv = jd.view
                val p = if (julia) jv else auto
                // render a smoothed follower of the pilot's camera (Settings.smoothCam); a set change snaps it
                if (camJulia != julia || !Settings.smoothCam(app)) { cam.reset(); camJulia = julia }
                if (julia) cam.step(frameDt, p.cx, p.cy, p.z, Autopilot.JULIA_HOME_Z, Autopilot.JULIA_MAX_Z)
                else cam.step(frameDt, p.cx, p.cy, p.z, 0.0, Autopilot.MAX_Z)
                val bmp = if (julia) r.render(cam.x, cam.y, cam.z, p.angle, jp.cx, jp.cy) else r.render(cam.x, cam.y, cam.z, p.angle)
                rendered++; gpuSum += r.lastMs
                renderedAt = SystemClock.elapsedRealtime()
                if (firstAfterStart) wakeRenderMs = renderedAt - startAt
                firstAfterStart = false
                if (v == null) {
                    if (bmp != null) frames.push(bmp, renderedAt)
                    val tq = SystemClock.elapsedRealtime()
                    ComplicationDataSourceUpdateRequester.create(app, ComponentName(app, LiveMandelService::class.java)).requestUpdateAll()
                    reqMs += SystemClock.elapsedRealtime() - tq
                }
                totMs += SystemClock.elapsedRealtime() - now
                stats(r)
            } catch (e: Throwable) {
                Log.e(TAG, "render failed, retrying in 2 s", e)
                renderer?.release(); renderer = null
                h.postDelayed(this, 2000)
                return
            }
            if (interval == Long.MAX_VALUE) return   // Still: one frame per wake
            // fixed rate: schedule from the previous due time, resync if we fell more than a tick behind
            nextDue = if (now - nextDue in 0..interval) nextDue + interval else now + interval
            h.postDelayed(this, maxOf(1L, nextDue - SystemClock.elapsedRealtime()))
        }
    }

    private fun maybeProbe(now: Long, nMax: Int) {
        if (probeBusy || now - lastProbeAt < PROBE_EVERY_MS) return
        lastProbeAt = now
        probeBusy = true
        val cx = auto.cx; val cy = auto.cy; val z = auto.z; val a = auto.angle
        probeH.post {
            try { probeResult = Probe.scan(cx, cy, z, a, nMax) } finally { probeBusy = false }
        }
    }

    /** Julia: plan the next waypoint when the pilot needs one, and probe the dive's view of J(c). */
    private fun maybeJuliaProbe(now: Long, nMax: Int) {
        if (probeBusy) return
        val needPlan = jp.needsPlan()
        if (!needPlan && now - lastProbeAt < PROBE_EVERY_MS) return
        lastProbeAt = now
        probeBusy = true
        val from = if (needPlan) jp.planFrom() else null
        val jc = jd.c
        val v = jd.view
        val cx = v.cx; val cy = v.cy; val z = v.z; val a = v.angle
        probeH.post {
            try {
                if (from != null) {
                    val t0 = SystemClock.elapsedRealtime()
                    planResult = JuliaPilot.plan(from[0], from[1], from[2], planRnd)
                    Log.i(TAG, "julia waypoint %s in %d ms".format(planResult?.let { "%.5f%+.5fi".format(it[0], it[1]) } ?: "none (fallback)", SystemClock.elapsedRealtime() - t0))
                    planDone = true
                }
                probeResult = Probe.scan(cx, cy, z, a, nMax, jc)
            } finally { probeBusy = false }
        }
    }

    private fun stats(r: GlRenderer) {
        val now = SystemClock.elapsedRealtime()
        if (now - statsAt < 5000) return
        val sec = (now - statsAt) / 1000.0
        val f = fetched.get()
        val view = if (r.julia) "julia c=%.5f%+.5fi z=%.2f %s boundary=%.0f%% interior=%.0f%%".format(jp.cx, jp.cy, jd.view.z, jd.view.phase,
            (lastProbe?.boundaryFrac ?: 0.0) * 100, (lastProbe?.interiorFrac ?: 0.0) * 100)
        else "z=%.2f %s interior=%.0f%%".format(auto.z, auto.phase, (lastProbe?.interiorFrac ?: 0.0) * 100)
        Log.i(TAG, (if (viewer != null) "viewer " else "") + "rendered/s=%.2f fetched/s=%.2f gpuMs=%.1f nMax=%d scale=%.2f %s reqMs=%.1f tickMs=%.1f held=%d lateMax=%d %s".format(
            rendered / sec, (f - statsFetched) / sec, if (rendered > 0) gpuSum / rendered else 0.0,
            r.governor.nMax, r.governor.scale, view, reqMs.toDouble() / maxOf(1, rendered), totMs.toDouble() / maxOf(1, rendered), held, lateMax, frames.stats()))
        held = 0; lateMax = 0
        reqMs = 0; totMs = 0
        statsAt = now; rendered = 0; gpuSum = 0.0; statsFetched = f
    }
}
