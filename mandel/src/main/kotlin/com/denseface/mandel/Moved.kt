package com.denseface.mandel

import android.Manifest
import android.content.ComponentName
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester

/**
 * When Alex last got up and moved (magic-todo bsta, Alex: "how long it's been since I got up ...
 * this is to check if I am staying on task it's not about exercise so even just a few steps over a
 * few seconds count"). The face shows the time since then left of the digital time.
 *
 * The step counter is cumulative and each event carries the time of its last step, so batched
 * events (the sensor hub holds them while the watch sleeps) still date the movement right. The
 * process stays alive (KeepAliveListener), so one registration covers the day; the hub is counting
 * steps anyway. On every display change we flush the hub's queue, so the readout is fresh the
 * moment the wrist comes up.
 */
object Moved {
    private const val TAG = "DenseMoved"
    private const val PREFS = "moved"
    private const val KEY = "lastMovedMs"

    /** Epoch ms of the last movement, or null before the first one is seen. */
    @Volatile var lastMovedMs: Long? = null
        private set

    private const val KEY_OFF = "offSinceMs"

    /** Off the wrist or on the charger (n71v): steps ignored, the still time frozen. */
    private val offWrist = OffWrist()
    @Volatile private var offBody = false
    @Volatile private var charging = false

    /** While the watch is off the wrist or charging: the frozen still time ("1h 5m"), else null. */
    fun frozenText(): String? = synchronized(this) {
        val last = lastMovedMs ?: return null
        offWrist.frozenStillMs(last)?.let { OffWrist.format(it) }
    }

    private val detector = StepWindow()
    private val walk = Walk(WALK_GAP_MS)
    private var started = false
    private var lastPushMs = 0L
    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null

    /** No step for this long ends a walk. */
    const val WALK_GAP_MS = 60_000L
    /** While walking, the face gets the step count at most this often. */
    private const val WALK_PUSH_MS = 10_000L

    /** The walk in progress (start epoch ms, steps so far), or null when not walking. */
    @Synchronized fun walking(nowMs: Long = System.currentTimeMillis()): Pair<Long, Long>? =
        if (walk.walking(nowMs)) walk.startMs!! to walk.steps else null

    // Flips the face back to the since-moved readout once the walk has ended.
    private val walkEnded = object : Runnable {
        override fun run() {
            val left = WALK_GAP_MS - (System.currentTimeMillis() - walk.lastStepMs)
            if (left > 0) main.postDelayed(this, left + 1_000) else app?.let { push(it) }
        }
    }

    fun granted(c: Context) =
        c.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    @Synchronized fun start(ctx: Context) {
        if (started) return
        val app = ctx.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        lastMovedMs = prefs.getLong(KEY, 0L).takeIf { it > 0 }
        prefs.getLong(KEY_OFF, 0L).takeIf { it > 0 }?.let { offWrist.set(true, it, lastMovedMs) }
        if (!granted(app)) {
            Log.w(TAG, "ACTIVITY_RECOGNITION not granted: adb shell pm grant com.denseface.mandel android.permission.ACTIVITY_RECOGNITION")
            return
        }
        val sm = app.getSystemService(SensorManager::class.java)
        val sensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: run {
            Log.w(TAG, "no step counter"); return
        }
        this.app = app
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val ageMs = (SystemClock.elapsedRealtimeNanos() - e.timestamp) / 1_000_000
                val atMs = System.currentTimeMillis() - ageMs.coerceAtLeast(0)
                val count = e.values[0].toLong()
                StepLog.add(app, atMs, count)  // steps-today graph (qkre)
                process(app, prefs, StepSample(e.timestamp / 1_000_000, atMs, count))
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        // Off the wrist (n71v): the wake-up off-body sensor (1 = worn, 0 = off), and the charger.
        sm.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT, true)?.let { ob ->
            sm.registerListener(object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) { offBody = e.values[0] < 0.5f; offChanged(app, prefs) }
                override fun onAccuracyChanged(s: Sensor?, a: Int) {}
            }, ob, SensorManager.SENSOR_DELAY_NORMAL, main)
        } ?: Log.w(TAG, "no off-body sensor: only the charger pauses the still time")
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                charging = i.action == Intent.ACTION_POWER_CONNECTED; offChanged(app, prefs)
            }
        }, IntentFilter().apply { addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED) },
            null, main, Context.RECEIVER_NOT_EXPORTED)
        charging = (app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        offChanged(app, prefs)
        // Batched up to 10 s while awake (it only fires while stepping, so the cost is during walks);
        // the display listener flushes when the wrist comes up.
        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL, 10_000_000, main)
        app.getSystemService(DisplayManager::class.java).registerDisplayListener(object : DisplayManager.DisplayListener {
            override fun onDisplayChanged(id: Int) { sm.flush(listener) }
            override fun onDisplayAdded(id: Int) {}
            override fun onDisplayRemoved(id: Int) {}
        }, main)
        started = true
        Log.i(TAG, "listening; last moved ${lastMovedMs?.let { (System.currentTimeMillis() - it) / 60_000 }} min ago")
    }

    private class StepSample(val tMs: Long, val atMs: Long, val count: Long)
    /** Off-body or charger state may have changed: start or end an off spell. Main thread. */
    private fun offChanged(ctx: Context, prefs: android.content.SharedPreferences) {
        val off = offBody || charging
        if (off == offWrist.off) return
        val now = System.currentTimeMillis()
        val before = lastMovedMs
        synchronized(this) { lastMovedMs = offWrist.set(off, now, before) }
        prefs.edit().putLong(KEY_OFF, offWrist.offSinceMs ?: 0L).putLong(KEY, lastMovedMs ?: 0L).apply()
        Log.i(TAG, if (off) "off (offBody=$offBody charging=$charging): still time paused at ${before?.let { (now - it) / 60_000 }} min"
            else "back on: still time resumes at ${lastMovedMs?.let { (now - it) / 60_000 }} min")
        push(ctx)
    }

    private fun process(ctx: Context, prefs: android.content.SharedPreferences, s: StepSample) {
        val isMove = detector.add(s.tMs, s.count, ignore = offWrist.offAt(s.atMs))
        val wasWalking = synchronized(this) {
            val was = walk.walking(s.atMs)
            walk.add(s.atMs, s.count, isMove, s.atMs - (s.tMs - detector.baseMs), detector.baseCount)
            was
        }
        if (isMove) moved(ctx, prefs, s.atMs)
        walkTick(ctx, wasWalking)
    }

    /** While walking, push the step count every [WALK_PUSH_MS], and once more when the walk ends. */
    private fun walkTick(ctx: Context, wasWalking: Boolean) {
        val now = System.currentTimeMillis()
        val w = walking(now) ?: return
        if (!wasWalking || now - lastPushMs >= WALK_PUSH_MS) {
            if (!wasWalking) Log.i(TAG, "walking since ${(now - w.first) / 1000} s, ${w.second} steps")
            push(ctx)
        }
        main.removeCallbacks(walkEnded)
        main.postDelayed(walkEnded, WALK_GAP_MS + 1_000)
    }

    private fun push(ctx: Context) {
        lastPushMs = System.currentTimeMillis()
        ComplicationDataSourceUpdateRequester.create(ctx, ComponentName(ctx, LiveMandelService::class.java)).requestUpdateAll()
    }

    private fun moved(ctx: Context, prefs: android.content.SharedPreferences, atMs: Long) {
        val prev = lastMovedMs
        if (prev != null && atMs <= prev) return
        lastMovedMs = atMs
        prefs.edit().putLong(KEY, atMs).apply()
        // The face counts up by itself (a time-difference text), so only a reset needs a push (a
        // walk in progress pushes its own, walkTick). Frames pick it up anyway.
        if (prev == null || atMs - prev > 60_000) {
            Log.i(TAG, "moved (${detector.runSteps}-step run); was still ${prev?.let { (atMs - it) / 60_000 }} min")
            push(ctx)
        }
    }
}

/**
 * "Got up": a run of at least [minSteps] steps at walking cadence, no two more than [maxGapMs]
 * apart (20 steps is about 11 s of walking). Feeds on step-counter samples (event time in ms,
 * cumulative count; the Pixel Watch 5 fires one event per step, ~0.55 s apart when walking).
 *
 * Was 4 steps within 30 s (bsta), which piano playing tripped (magic-todo 45gt, Alex: "let's not
 * have it assume i got up just because step tracker registered a single step"): arm motion makes
 * the counter log stray steps a few seconds apart; real walking is a steady run. 10 steps within
 * 2 s gaps still let piano through (n71v, Alex: "it thinks I'm walking a good bit but I'm
 * definitely just playing"), so since 2.13 it takes 20 steps with no gap over 1.5 s (walking is
 * ~0.55 s a step). A wrist-posture gate (2.11) was tried and dropped as too complex and fragile.
 *
 * The first sample after a (re)start only sets the baseline. A sample that adds several steps at
 * once continues the run only if its gap fits that many steps at cadence (n steps within
 * n x [maxGapMs]); otherwise it counts as one stray step. While a run has [minSteps] or more, every
 * sample returns true (so the last movement is the run's last step), and [baseMs] / [baseCount]
 * are the sample the run counts from.
 */
class StepWindow(private val minSteps: Long = 20, private val maxGapMs: Long = 1_500) {
    private var lastMs = 0L
    private var lastCount = -1L
    var baseMs = 0L; private set
    var baseCount = 0L; private set

    /** Steps in the current run (0 before the first step). */
    val runSteps get() = if (lastCount < 0) 0L else lastCount - baseCount

    /** Adds a sample; true if it is part of a movement. [ignore]: the watch was off the wrist or
     *  charging ([OffWrist]), so these steps break any run instead of extending it. */
    fun add(tMs: Long, count: Long, ignore: Boolean = false): Boolean {
        if (lastCount < 0 || count < lastCount) {  // first sample, or counter reset (reboot)
            lastMs = tMs; lastCount = count; baseMs = tMs; baseCount = count
            return false
        }
        val d = count - lastCount
        if (d == 0L) return false
        if (ignore) {  // the next run counts from here
            lastMs = tMs; lastCount = count; baseMs = tMs; baseCount = count
            return false
        }
        if (tMs - lastMs > d * maxGapMs) {  // a pause: this step starts a new run
            baseMs = tMs; baseCount = count - 1
        }
        lastMs = tMs; lastCount = count
        return count - baseCount >= minSteps
    }
}

/**
 * A walk (magic-todo ec14, Alex: "if I'm walking then it should show time and number of steps"):
 * starts with a movement ([StepWindow]) and lasts while steps keep coming less than [gapMs] apart.
 * Times are epoch ms, counts the step counter's cumulative value.
 */
class Walk(private val gapMs: Long = 60_000) {
    var startMs: Long? = null; private set
    private var startCount = 0L
    var lastStepMs = 0L; private set
    private var count = 0L

    /** A step-counter sample at [atMs]. moved: the sample completed a movement, counted from
     *  (baseMs, baseCount). */
    fun add(atMs: Long, count: Long, moved: Boolean, baseMs: Long, baseCount: Long) {
        if (count < this.count) startMs = null  // counter reset
        if (startMs != null && atMs - lastStepMs > gapMs) startMs = null  // the last walk ended
        if (moved && startMs == null) { startMs = baseMs; startCount = baseCount }
        if (count != this.count) lastStepMs = atMs
        this.count = count
    }

    fun walking(nowMs: Long) = startMs != null && nowMs - lastStepMs <= gapMs
    val steps get() = count - startCount
}
