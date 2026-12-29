package com.denseface.nextevent

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.util.Log
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * Quick one-off alarms (Next event 2.0, DENSE-qndvnv; Alex, magic-todo 321j: "one off alarms instead
 * of alarms that clutter up a list forever"). Since 2.1 (magic-todo vcgr: "I want to be able to have
 * multiple one-off alarms scheduled") any number can be pending at once; each is gone once it has
 * rung, been snoozed or been cancelled.
 *
 * Only the earliest pending one is registered with AlarmManager.setAlarmClock at a time, so the system
 * treats it like Clock's (exact, wakes the watch, allowed in Doze) and NextAlarmService shows it on the
 * face; when it rings, the next one is registered.
 *
 * Stored as local date-times in device-protected storage, so a reboot before the first unlock still
 * finds and re-registers them ([Reschedule] is direct-boot aware), and "7:00 AM" stays 7:00 AM when
 * the time zone changes.
 */
object QuickAlarm {
    const val TAG = "DenseQuickAlarm"
    const val CHANNEL = "quick_alarm"
    const val NOTIFY_RING = 1
    const val NOTIFY_MISSED = 2

    /** Ringing lasts this long, then it snoozes by itself, at most [MAX_AUTO_SNOOZES] times. */
    val RING_FOR: Duration = Duration.ofMinutes(10)
    val SNOOZE: Duration = Duration.ofMinutes(10)
    const val MAX_AUTO_SNOOZES = 2

    /** After a reboot or with the watch off, an alarm missed by less than this still rings at once. */
    val LATE_RING: Duration = Duration.ofHours(1)

    /** A pending alarm: when, and how many times it has already snoozed by itself unanswered. */
    data class Alarm(val at: LocalDateTime, val autoSnoozes: Int = 0)

    private const val PREFS = "quick_alarm"
    /** "2026-12-05T07:00,0;2026-12-05T09:30,1": the pending alarms, earliest first (2.1+). */
    private const val KEY_ALARMS = "alarms"
    /** 2.0's single pending alarm; read once and moved into [KEY_ALARMS]. */
    private const val KEY_AT = "at"
    /** The ringing alarm's auto-snooze count (kept while it rings, for [mayAutoSnooze]). */
    private const val KEY_AUTO_SNOOZES = "auto_snoozes"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun encode(alarms: List<Alarm>): String = alarms.sortedBy { it.at }.joinToString(";") { "${it.at},${it.autoSnoozes}" }

    fun decode(s: String?): List<Alarm> = s.orEmpty().split(";").filter { it.isNotBlank() }.mapNotNull { part ->
        runCatching {
            val (at, n) = (part.split(",") + "0").let { it[0] to it[1] }
            Alarm(LocalDateTime.parse(at), n.toIntOrNull() ?: 0)
        }.getOrNull()
    }.sortedBy { it.at }

    /** The pending alarms, earliest first. */
    @Synchronized
    fun alarms(ctx: Context): List<Alarm> {
        val p = prefs(ctx)
        val list = decode(p.getString(KEY_ALARMS, null))
        val legacy = p.getString(KEY_AT, null) ?: return list
        // 2.0 kept one alarm under KEY_AT, its auto-snooze count under KEY_AUTO_SNOOZES.
        val merged = add(list, Alarm(LocalDateTime.parse(legacy), p.getInt(KEY_AUTO_SNOOZES, 0)))
        p.edit().putString(KEY_ALARMS, encode(merged)).remove(KEY_AT).commit()
        return merged
    }

    @Synchronized
    private fun save(ctx: Context, alarms: List<Alarm>) {
        // commit, not apply: an alarm must be on disk before the app can be killed.
        prefs(ctx).edit().putString(KEY_ALARMS, encode(alarms)).commit()
    }

    /** [alarms] plus [a]; an alarm already at the same minute is replaced, not doubled. */
    fun add(alarms: List<Alarm>, a: Alarm): List<Alarm> =
        (alarms.filterNot { it.at.truncatedTo(ChronoUnit.MINUTES) == a.at.truncatedTo(ChronoUnit.MINUTES) } + a).sortedBy { it.at }

    /** The pending alarm times, earliest first. */
    fun pending(ctx: Context): List<LocalDateTime> = alarms(ctx).map { it.at }

    /** The time the picker starts at: the current time, truncated to the minute. */
    fun defaultPickerTime(now: LocalTime = LocalTime.now()): LocalTime =
        now.truncatedTo(ChronoUnit.MINUTES)

    fun epochMs(at: LocalDateTime, zone: ZoneId = ZoneId.systemDefault()): Long =
        at.atZone(zone).toInstant().toEpochMilli()

    /** Picked [time]: adds an alarm at its next occurrence and returns that. Other pending alarms stay. */
    fun setAt(ctx: Context, time: LocalTime): LocalDateTime {
        val at = nextOccurrence(time, ZonedDateTime.now())
        set(ctx, at, autoSnoozes = 0)
        return at
    }

    /** Adds an alarm at [at] (alongside any others) and registers the earliest. */
    internal fun set(ctx: Context, at: LocalDateTime, autoSnoozes: Int) {
        save(ctx, add(alarms(ctx), Alarm(at, autoSnoozes)))
        Log.i(TAG, "set $at (auto-snoozes so far $autoSnoozes)")
        schedule(ctx)
    }

    /** Cancels the pending alarm at [at]. */
    fun cancel(ctx: Context, at: LocalDateTime) {
        save(ctx, alarms(ctx).filterNot { it.at == at })
        Log.i(TAG, "cancelled $at")
        schedule(ctx)
    }

    /** Cancels every pending alarm. */
    fun cancelAll(ctx: Context) {
        save(ctx, emptyList())
        unregister(ctx)
        Log.i(TAG, "cancelled all")
        NextAlarmService.requestUpdate(ctx)
    }

    /** Snooze from the ring screen or notification: rings again in [SNOOZE], resets the auto-snooze count. */
    fun snooze(ctx: Context, auto: Boolean = false) {
        val n = if (auto) prefs(ctx).getInt(KEY_AUTO_SNOOZES, 0) + 1 else 0
        prefs(ctx).edit().remove(KEY_AUTO_SNOOZES).commit()
        set(ctx, LocalDateTime.now().plus(SNOOZE).truncatedTo(ChronoUnit.SECONDS), n)
    }

    /** Whether the ringing alarm may still snooze by itself after ringing for [RING_FOR]. */
    fun mayAutoSnooze(ctx: Context): Boolean = prefs(ctx).getInt(KEY_AUTO_SNOOZES, 0) < MAX_AUTO_SNOOZES

    /** The alarms due by [nowMs] ([zone]) and the ones still to come. */
    fun splitDue(alarms: List<Alarm>, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<List<Alarm>, List<Alarm>> =
        alarms.partition { epochMs(it.at, zone) <= nowMs }

    /**
     * Ringing starts: every alarm that is due stops being pending (several due at once ring as one),
     * the ringing one's auto-snooze count is kept for [mayAutoSnooze], and the next one is registered.
     */
    fun startRinging(ctx: Context) {
        val (due, rest) = splitDue(alarms(ctx), System.currentTimeMillis() + 1_000)
        Log.i(TAG, "ringing for ${due.map { it.at }}; still pending ${rest.map { it.at }}")
        if (due.isNotEmpty()) prefs(ctx).edit().putInt(KEY_AUTO_SNOOZES, due.maxOf { it.autoSnoozes }).commit()
        save(ctx, rest)
        schedule(ctx)
    }

    /** Ringing stopped without a snooze: forget the ringing alarm. Other pending alarms stay. */
    fun clearRinging(ctx: Context) {
        prefs(ctx).edit().remove(KEY_AUTO_SNOOZES).commit()
    }

    /**
     * (Re-)registers the earliest pending alarm with AlarmManager. Called on set, boot, time/zone
     * change, app update and whenever the app's screens open, so a lost registration heals itself. An
     * alarm whose time passed while it couldn't fire (watch off) rings now if it is less than
     * [LATE_RING] late, and is dropped with a "missed" notification if later than that.
     */
    fun schedule(ctx: Context) {
        val now = System.currentTimeMillis()
        val (past, future) = splitDue(alarms(ctx), now)
        val (late, dropped) = past.partition { now - epochMs(it.at) < LATE_RING.toMillis() }
        if (dropped.isNotEmpty()) {
            Log.w(TAG, "${dropped.map { it.at }} missed by over $LATE_RING; dropped")
            save(ctx, late + future)
            dropped.forEach { missed(ctx, it.at) }
        }
        val next = future.firstOrNull()
        if (next == null) unregister(ctx) else {
            val ms = epochMs(next.at)
            ctx.getSystemService(AlarmManager::class.java).setAlarmClock(AlarmManager.AlarmClockInfo(ms, showPI(ctx)), firePI(ctx))
            Log.i(TAG, "scheduled ${next.at} (${Instant.ofEpochMilli(ms)}); ${future.size} pending")
        }
        if (late.isNotEmpty()) {
            Log.w(TAG, "${late.map { it.at }} passed while it couldn't fire; ringing now")
            RingService.start(ctx)
        }
        NextAlarmService.requestUpdate(ctx)
    }

    private fun unregister(ctx: Context) = ctx.getSystemService(AlarmManager::class.java).cancel(firePI(ctx))

    /** Fires the alarm (RingService via [Fire]). */
    private fun firePI(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 10, Intent(ctx, Fire::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** What the system (and the face's alarm slot) opens for this alarm: the quick-alarm screen. */
    fun showPI(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 11, Intent(ctx, QuickAlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The next time the clock reads [time] after [now]: later today, else tomorrow (the current minute counts as passed). */
    fun nextOccurrence(time: LocalTime, now: ZonedDateTime): LocalDateTime {
        val today = now.toLocalDate().atTime(time)
        val nowMinute = now.toLocalDateTime().truncatedTo(ChronoUnit.MINUTES)
        return if (today.isAfter(nowMinute)) today else today.plusDays(1)
    }

    /** "in 7h 12m" / "in 25m" / "in <1m" until it rings, for the confirmation. */
    fun untilLabel(from: Long, to: Long): String {
        val m = (to - from) / 60_000
        return when {
            m < 1 -> "in <1m"
            m < 60 -> "in ${m}m"
            else -> "in ${m / 60}h ${m % 60}m"
        }
    }

    fun channel(ctx: Context) {
        // Silent channel: the ring is RingService's own vibration (no tone ever).
        val ch = NotificationChannel(CHANNEL, "Quick alarm", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)
            enableVibration(false)
            setBypassDnd(true)
        }
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun missed(ctx: Context, at: LocalDateTime) {
        channel(ctx)
        val label = NextAlarmService.timeLabel(epochMs(at), ZoneId.systemDefault(), android.text.format.DateFormat.is24HourFormat(ctx))
        val n = android.app.Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle("Missed alarm $label")
            .setContentText("The watch was off when it was due")
            .setAutoCancel(true)
            .build()
        runCatching { ctx.getSystemService(NotificationManager::class.java).notify(NOTIFY_MISSED + at.hashCode().and(0xffff), n) } // one per missed alarm
    }

    /** AlarmManager fired the alarm. */
    class Fire : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Log.i(TAG, "fire")
            RingService.start(context)
        }
    }

    /** Boot (also before the first unlock), clock or zone change, app update: register the alarm again. */
    class Reschedule : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Log.i(TAG, "reschedule on ${intent.action}")
            schedule(context)
        }
    }
}
