package com.denseface.nextevent

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.text.format.DateFormat
import android.util.Log
import androidx.wear.protolayout.expression.DynamicBuilders.DynamicInstant
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * "Next alarm with countdown" (Dense 5.1, magic-todo r96n): the next alarm the system knows about
 * (AlarmManager.getNextAlarmClock, whichever app set it), as text = its time ("6:15AM", or "18:15" in
 * 24-hour mode) and title = its weekday ("Mon") when it is a day or more away.
 * RANGED_VALUE (Dense's top slot asks for it first): the same text and title, value = minutes until it
 * rings, counting down live (a dynamic value), max ALARM_MAX, which tells the face to colour the time
 * by how soon it is (the next event's countdown scale). No alarm: text "Set" (the face shows the alarm
 * icon only). Tap: the quick-alarm screen (2.0, QuickAlarmActivity), which links on to Clock's list.
 */
class NextAlarmService : SuspendingComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        build(type, System.currentTimeMillis() + 8 * HOUR)

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData {
        val next = getSystemService(AlarmManager::class.java).nextAlarmClock
        // 321j: one line per update, so `logcat -s DenseAlarm` shows what the face was told and which app set it.
        Log.i(TAG, "type=${request.complicationType} next=${next?.triggerTime?.let { Instant.ofEpochMilli(it) }} " +
            "by=${next?.showIntent?.creatorPackage}")
        return build(request.complicationType, next?.triggerTime)
    }

    private fun build(type: ComplicationType, at: Long?): ComplicationData {
        fun txt(s: String) = PlainComplicationText.Builder(s).build()
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val time = at?.let { timeLabel(it, zone, DateFormat.is24HourFormat(this)) } ?: IDLE
        val day = at?.takeIf { it - now >= DAY }?.let {
            DateTimeFormatter.ofPattern("EEE", Locale.getDefault()).format(Instant.ofEpochMilli(it).atZone(zone))
        }
        val desc = txt(if (at == null) "No alarm set" else "Next alarm ${listOfNotNull(day, time).joinToString(" ")}")
        // 2.0 (DENSE-qndvnv): always the quick-alarm screen, which also links to the alarm's own app.
        val tap = QuickAlarm.showPI(this)
        val icon = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_alarm)).build()
        return when (type) {
            ComplicationType.RANGED_VALUE -> {
                val b = if (at == null) RangedValueComplicationData.Builder(0f, 0f, ALARM_MAX, desc)
                else RangedValueComplicationData.Builder(minutesTo(at), ((at - now) / 60_000f).coerceIn(0f, ALARM_MAX), 0f, ALARM_MAX, desc)
                b.setText(txt(time)).setTitle(day?.let { txt(it) }).setMonochromaticImage(icon).setTapAction(tap).build()
            }
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(txt(time), desc)
                .setTitle(day?.let { txt(it) }).setMonochromaticImage(icon).setTapAction(tap).build()
            else -> NoDataComplicationData()
        }
    }

    /** Whole minutes from now until [ms], counting down live on the face between updates. */
    private fun minutesTo(ms: Long) = DynamicInstant.platformTimeWithSecondsPrecision()
        .durationUntil(DynamicInstant.withSecondsPrecision(Instant.ofEpochMilli(ms))).toIntMinutes().asFloat()

    /** Updates the complication as soon as an alarm is set, changed, dismissed or rings. */
    class Changed : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            requestUpdate(context)
            if (intent.action != AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED) {
                NextEventService.requestUpdate(context)
            }
        }
    }

    companion object {
        /** Marks the value as minutes until the next alarm for the face (gen_watchface.py ALARM_MAX). */
        const val ALARM_MAX = 525_602f
        /** Text when no alarm is set; the face shows the alarm icon alone (gen_watchface.py RECT_SLOTS idle words). */
        const val IDLE = "Set"
        private const val TAG = "DenseAlarm"
        private const val HOUR = 3_600_000L
        private const val DAY = 24 * HOUR

        fun requestUpdate(ctx: Context) {
            // Can fail before the first unlock after a reboot (QuickAlarm.Reschedule); the face asks again later.
            runCatching {
                ComplicationDataSourceUpdateRequester.create(ctx, ComponentName(ctx, NextAlarmService::class.java))
                    .requestUpdateAll()
            }
        }

        /** "6:15AM" (the look Clock's own complication had on the face), "18:15" in 24-hour mode. */
        fun timeLabel(ms: Long, zone: ZoneId, is24: Boolean): String =
            DateTimeFormatter.ofPattern(if (is24) "H:mm" else "h:mma", Locale.US)
                .format(Instant.ofEpochMilli(ms).atZone(zone))
    }
}
