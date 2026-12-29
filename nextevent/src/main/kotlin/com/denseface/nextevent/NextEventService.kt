package com.denseface.nextevent

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.text.format.DateFormat
import android.util.Log
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationText
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import androidx.wear.protolayout.expression.DynamicBuilders.DynamicInstant
import java.time.Instant
import java.time.ZoneId

/**
 * LONG_TEXT: text = event title, title = when ("2:30 PM" tomorrow, "Wed 2:30 PM"). SHORT_TEXT: text = start time,
 * title = day ("Wed") when it is later than tomorrow. RANGED_VALUE (Dense's bottom slot asks for it first): LONG_TEXT's
 * text and title, and for a timed event one live value (countdownValue): minutes (fractional) until it begins, negative once
 * it has begun, min = minus its length, max COUNTDOWN_MAX; the face says "in 2h 5m" while it is >= 1 and
 * "25m left" (value - min) after the start, by itself, with no update at the start. All-day: 0. A one-shot alarm
 * at the next start/end (scheduleWake) requests a fresh pick, with the 5 min period as backup. Reads the watch's
 * own synced calendar (WearableCalendarContract, authority com.google.android.wearable.provider.calendar).
 */
class NextEventService : SuspendingComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? {
        val now = System.currentTimeMillis()
        val e = Event("Dentist", now + 26 * HOUR, now + 27 * HOUR, false)
        return build(type, e, whenLabel(e, now, ZoneId.systemDefault(), DateFormat.is24HourFormat(this)), null)
    }

    override fun onComplicationActivated(complicationInstanceId: Int, type: ComplicationType) {
        CalendarWatchJob.ensureScheduled(this)
    }

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData {
        val fake = FakeEvents.events(this, System.currentTimeMillis())
        if (fake == null && checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            val tap = PendingIntent.getActivity(
                this, 0, Intent(this, PermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val e = Event("Calendar access needed", 0, 0, false)
            return build(request.complicationType, e, "Tap to allow", tap, short = "Allow")
        }
        CalendarWatchJob.ensureScheduled(this)
        val now = System.currentTimeMillis()
        val all = fake ?: query(this, now)
        val e = pickNext(all, now) ?: return NoDataComplicationData()
        scheduleWake(this, nextBoundary(all, now))
        val label = whenLabel(e, now, ZoneId.systemDefault(), DateFormat.is24HourFormat(this))
        return build(request.complicationType, e, label, openCalendar(this))
    }

    private fun build(type: ComplicationType, e: Event, label: String, tap: PendingIntent?, short: String? = null): ComplicationData {
        fun txt(s: String) = PlainComplicationText.Builder(s).build()
        val desc = txt("${e.title}, $label")
        return when (type) {
            ComplicationType.RANGED_VALUE -> {
                val now = System.currentTimeMillis()
                val min = countdownMin(e)
                // Dynamic: whole minutes until the start, live; negative once it has started (down to min).
                val value = if (e.allDay) 0f else countdownValue(e, now)
                val builder = if (e.allDay) RangedValueComplicationData.Builder(0f, 0f, COUNTDOWN_MAX, desc)
                else RangedValueComplicationData.Builder(minutesTo(e.begin), value, min, COUNTDOWN_MAX, desc)
                builder.setText(txt(e.title)).setTitle(txt(label)).setTapAction(tap).build()
            }

            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(txt(e.title), desc)
                .setTitle(txt(label)).setTapAction(tap).build()

            ComplicationType.SHORT_TEXT -> {
                // "Wed 2:30 PM" -> text "2:30", title "Wed"; today/tomorrow -> just the start time.
                val parts = label.split(" ")
                val time = short ?: parts.firstOrNull { it.contains(':') } ?: "all day"
                val day = parts.takeWhile { !it.contains(':') }.joinToString(" ")
                    .removeSuffix(", all day").removeSuffix(",").replace("Tomorrow", "Tmrw")
                    .takeIf { it.isNotEmpty() && short == null }
                ShortTextComplicationData.Builder(txt(time), desc)
                    .setTitle(day?.let { txt(it) }).setTapAction(tap).build()
            }

            else -> NoDataComplicationData()
        }
    }

    /** Minutes (fractional, negative after [ms]) from now until [ms], live on the face between updates. */
    private fun minutesTo(ms: Long) = DynamicInstant.platformTimeWithSecondsPrecision()
        .durationUntil(DynamicInstant.withSecondsPrecision(Instant.ofEpochMilli(ms))).toIntSeconds().asFloat().div(60f)

    companion object {
        const val HOUR = 3_600_000L
        private const val DAY = 24 * HOUR

        private fun query(ctx: Context, now: Long): List<Event> {
            // All-day instances sit at UTC midnight, so start a day back to keep today's.
            val uri = Uri.parse("content://com.google.android.wearable.provider.calendar/instances/when/${now - DAY}/${now + 60 * DAY}")
            val out = mutableListOf<Event>()
            // No sort order: this provider throws "Sort order is not supported". pickNext doesn't need one.
            // A provider error shows as no event rather than crashing the service.
            val cursor = try {
                ctx.contentResolver.query(uri, arrayOf("title", "begin", "end", "allDay"), null, null, null)
            } catch (e: RuntimeException) {
                Log.w("NextEvent", "calendar query failed", e)
                null
            }
            cursor?.use { c ->
                while (c.moveToNext()) {
                    out += Event(c.getString(0) ?: "(no title)", c.getLong(1), c.getLong(2), c.getInt(3) == 1)
                }
            }
            return out
        }

        private fun openCalendar(ctx: Context): PendingIntent? {
            val launch = ctx.packageManager.getLaunchIntentForPackage("com.google.android.calendar") ?: return null
            return PendingIntent.getActivity(ctx, 1, launch, PendingIntent.FLAG_IMMUTABLE)
        }

        /**
         * One-shot alarm at [at] that asks for a fresh complication (UpdateReceiver), so the face moves on
         * when an event ends or the next one starts: Wear OS throttles UPDATE_PERIOD well past 5 min.
         * Exact when allowed (USE_EXACT_ALARM), else inexact; replaces the previous one. null cancels.
         */
        fun scheduleWake(ctx: Context, at: Long?) {
            val am = ctx.getSystemService(AlarmManager::class.java) ?: return
            val pi = PendingIntent.getBroadcast(
                ctx, 2, Intent(ctx, UpdateReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            if (at == null) { am.cancel(pi); return }
            try {
                if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } catch (e: SecurityException) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        }

        fun requestUpdate(ctx: Context) {
            ComplicationDataSourceUpdateRequester.create(ctx, ComponentName(ctx, NextEventService::class.java))
                .requestUpdateAll()
        }
    }
}

/** Fires from the alarm NextEventService.scheduleWake sets at an event's start or end. */
class UpdateReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) = NextEventService.requestUpdate(ctx)
}
