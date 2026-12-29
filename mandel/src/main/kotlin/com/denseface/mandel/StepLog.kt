package com.denseface.mandel

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Steps per minute for each day (magic-todo qkre, Alex: "open up a graph of steps over time
 * today when I touch it", then "zoom in or out ... minute resolution at the finest ... a whole year"). Fed by the same step-counter events as [Moved]; [StepsActivity] draws it.
 * Only steps seen while Live Mandelbrot runs are logged, so the first day starts at the install and
 * the total can differ from the face's Fitbit count. Steps taken while the process was dead (same
 * boot) land in the bucket of the first event after it comes back.
 *
 * Files: filesDir/steps/YYYY-MM-DD.txt, 1440 comma-separated counts (about 3 KB a day); files from
 * Mandelbrot 2.6 hold 288 five-minute counts and are spread over their minutes on load. The
 * step counter's samples carry their own timestamps, so a minute is the real resolution.
 */
object StepLog {
    private const val TAG = "DenseSteps"
    private const val PREFS = "steplog"
    const val KEEP_DAYS = 3660L  // ten years, ~11 MB
    private const val SAVE_MS = 60_000L

    private var tracker: StepTracker? = null
    private var lastSaveMs = 0L

    /** A step-counter sample: [count] cumulative since boot, dated [atMs] (epoch ms). Main thread. */
    @Synchronized fun add(ctx: Context, atMs: Long, count: Long) {
        val t = tracker(ctx)
        val zone = ZoneId.systemDefault()
        val day = Instant.ofEpochMilli(atMs).atZone(zone).toLocalDate()
        val before = t.day
        t.add(day, bucketOf(atMs, zone), count, bootMs())
        if (before != null && before != day) save(ctx, before, t.previous!!)  // the day rolled over
        if (atMs - lastSaveMs >= SAVE_MS) save(ctx)
    }

    /** Today's buckets (a copy), from memory, else from the file. */
    @Synchronized fun today(ctx: Context): IntArray {
        val today = LocalDate.now()
        val t = tracker
        if (t != null && t.day == today) return t.buckets.copyOf()
        return load(ctx, today) ?: IntArray(BUCKETS)
    }

    /** Logged days from [since] on, oldest first, today from memory (copies). */
    @Synchronized fun days(ctx: Context, since: LocalDate): Map<LocalDate, IntArray> {
        val out = sortedMapOf<LocalDate, IntArray>()
        File(ctx.filesDir, "steps").listFiles()?.forEach { f ->
            val d = runCatching { LocalDate.parse(f.name.removeSuffix(".txt")) }.getOrNull() ?: return@forEach
            if (!d.isBefore(since)) load(ctx, d)?.let { out[d] = it }
        }
        out[LocalDate.now()] = today(ctx)
        return out
    }

    /** Epoch ms of the first logged sample ever (the log starts there), or 0. */
    fun startedMs(ctx: Context) = prefs(ctx).getLong("startedMs", 0L)

    @Synchronized fun save(ctx: Context) {
        val t = tracker ?: return
        val day = t.day ?: return
        save(ctx, day, t.buckets)
    }

    private fun save(ctx: Context, day: LocalDate, buckets: IntArray) {
        lastSaveMs = System.currentTimeMillis()
        val dir = File(ctx.filesDir, "steps").apply { mkdirs() }
        File(dir, "$day.txt").writeText(buckets.joinToString(","))
        val t = tracker!!
        prefs(ctx).edit().putLong("lastCount", t.lastCount).putLong("bootMs", t.bootMs).apply()
        dir.listFiles()?.forEach { f ->
            val d = runCatching { LocalDate.parse(f.name.removeSuffix(".txt")) }.getOrNull()
            if (d != null && d.isBefore(day.minusDays(KEEP_DAYS))) f.delete()
        }
    }

    private fun tracker(ctx: Context): StepTracker = tracker ?: run {
        val p = prefs(ctx)
        if (p.getLong("startedMs", 0L) == 0L) p.edit().putLong("startedMs", System.currentTimeMillis()).apply()
        val today = LocalDate.now()
        StepTracker(p.getLong("lastCount", -1L), p.getLong("bootMs", 0L), today, load(ctx, today) ?: IntArray(BUCKETS))
            .also { tracker = it; Log.i(TAG, "step log: ${it.buckets.sum()} steps so far today") }
    }

    private fun load(ctx: Context, day: LocalDate): IntArray? = runCatching {
        parse(File(File(ctx.filesDir, "steps"), "$day.txt").readText())
    }.getOrNull()

    /** A day file's counts as [BUCKETS] minutes; an old 288-count file is spread evenly over each 5 min. */
    fun parse(text: String): IntArray {
        val v = text.trim().split(",").map { it.trim().toIntOrNull() ?: 0 }
        if (v.size != BUCKETS && v.size > 0 && BUCKETS % v.size == 0) {
            val k = BUCKETS / v.size
            return IntArray(BUCKETS) { i -> v[i / k] / k + if (i % k < v[i / k] % k) 1 else 0 }
        }
        return IntArray(BUCKETS) { v.getOrNull(it) ?: 0 }
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Wall-clock time of the last boot, to the minute (it drifts a little as the clock is corrected). */
    private fun bootMs() = (System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 60_000 * 60_000

    const val BUCKET_MIN = 1
    const val BUCKETS = 24 * 60 / BUCKET_MIN

    fun bucketOf(atMs: Long, zone: ZoneId): Int {
        val t = Instant.ofEpochMilli(atMs).atZone(zone)
        return ((t.hour * 60 + t.minute) / BUCKET_MIN).coerceIn(0, BUCKETS - 1)
    }
}

/**
 * Pure part of [StepLog]: turns cumulative step-counter samples into per-bucket step counts for the
 * current day. [lastCount] is the last sample's count (-1: none yet), [bootMs] the boot it came from;
 * a sample from another boot counts its whole value (the counter restarts at 0 on boot), and a
 * sample from the same boot after a gap counts everything since [lastCount].
 */
class StepTracker(lastCount: Long, bootMs: Long, day: LocalDate?, buckets: IntArray) {
    var lastCount = lastCount; private set
    var bootMs = bootMs; private set
    var day: LocalDate? = day; private set
    var buckets = buckets; private set
    /** The day before the last rollover, so it can be saved. */
    var previous: IntArray? = null; private set

    fun add(day: LocalDate, bucket: Int, count: Long, bootMs: Long) {
        val sameBoot = kotlin.math.abs(bootMs - this.bootMs) <= 120_000
        val delta = when {
            lastCount < 0 -> 0L                          // first sample ever: baseline only
            !sameBoot || count < lastCount -> count      // rebooted: the counter started over
            else -> count - lastCount
        }
        lastCount = count
        this.bootMs = bootMs
        if (this.day != day) {
            if (this.day != null && day.isBefore(this.day)) return  // a late sample from yesterday
            previous = buckets
            buckets = IntArray(buckets.size)
            this.day = day
        }
        if (delta > 0) buckets[bucket] += delta.toInt()
    }
}
