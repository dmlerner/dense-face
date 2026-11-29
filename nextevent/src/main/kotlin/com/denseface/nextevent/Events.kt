package com.denseface.nextevent

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** One calendar instance as stored by the watch's calendar provider (times in epoch ms). */
data class Event(val title: String, val begin: Long, val end: Long, val allDay: Boolean)

/**
 * Which event to show (magic-todo m5ph, Alex: "show time left in current event when in an event"):
 * the timed event you're in (the one ending soonest, if several), unless another starts before it
 * ends (a meeting inside a long work block), in which case that next one, with its countdown, until
 * it starts and becomes the current one. Back-to-back events keep the current one to its end.
 * Not in one: the next timed event. All-day events only when there is no timed one, since they'd
 * otherwise hide the next real appointment all day.
 */
fun pickNext(events: List<Event>, nowMs: Long): Event? {
    val timed = events.filter { !it.allDay && it.end > nowMs }
    val current = timed.filter { it.begin <= nowMs }.minByOrNull { it.end }
    val upcoming = timed.filter { it.begin > nowMs }.minByOrNull { it.begin }
    return when {
        current != null && (upcoming == null || upcoming.begin >= current.end) -> current
        upcoming != null -> upcoming
        else -> events.filter { it.allDay && it.end > nowMs }.minByOrNull { it.begin }
    }
}

/** True for a timed event that has started and not ended: the face then shows the time left in it. */
fun inProgress(e: Event, nowMs: Long): Boolean = !e.allDay && e.begin <= nowMs && e.end > nowMs

/** Whole minutes left in an event you're in (0 otherwise), at most a year. */
fun minutesLeft(e: Event, nowMs: Long): Float =
    if (!inProgress(e, nowMs)) 0f else ((e.end - nowMs) / 60_000L).coerceAtMost(525_600L).toFloat()

/** Whole minutes until the event starts, 0 once started or for all-day events, at most a year. */
fun minutesUntil(e: Event, nowMs: Long): Float =
    if (e.allDay || e.begin <= nowMs) 0f else ((e.begin - nowMs) / 60_000L).coerceAtMost(525_600L).toFloat()

/**
 * When the event is, short enough for one line on the face:
 * today "2:30 – 3:30 PM" (or "now – 3:30 PM" once started), tomorrow "2:30 PM" if that time has
 * passed today, else "Tmrw 2:30 PM",
 * within a week "Wed 2:30 PM", later "Nov 24 2:30 PM"; all-day events "Tomorrow, all day" etc.
 */
fun whenLabel(e: Event, nowMs: Long, zone: ZoneId, is24h: Boolean, locale: Locale = Locale.getDefault()): String {
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    // All-day instances are stored at UTC midnight of their date.
    val day = if (e.allDay) Instant.ofEpochMilli(e.begin).atZone(ZoneOffset.UTC).toLocalDate()
    else Instant.ofEpochMilli(e.begin).atZone(zone).toLocalDate()
    val start = Instant.ofEpochMilli(e.begin).atZone(zone).toLocalTime()
    val end = Instant.ofEpochMilli(e.end).atZone(zone).toLocalTime()

    fun t(time: LocalTime, amPm: Boolean = true): String = when {
        is24h -> time.format(DateTimeFormatter.ofPattern("H:mm", locale))
        amPm -> time.format(DateTimeFormatter.ofPattern("h:mm a", locale))
        else -> time.format(DateTimeFormatter.ofPattern("h:mm", locale))
    }

    fun dayName(d: LocalDate): String {
        val days = ChronoUnit.DAYS.between(today, d)
        return when {
            days <= 0 -> "Today"
            days == 1L -> "Tomorrow"
            days < 7 -> d.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
            else -> d.format(DateTimeFormatter.ofPattern("MMM d", locale))
        }
    }

    if (e.allDay) return "${dayName(day)}, all day"
    if (day <= today) {
        val endsToday = Instant.ofEpochMilli(e.end).atZone(zone).toLocalDate() == today
        val endText = if (endsToday) t(end) else "${dayName(Instant.ofEpochMilli(e.end).atZone(zone).toLocalDate())} ${t(end)}"
        if (e.begin <= nowMs) return "now – $endText"
        // "2:30 – 3:30 PM" when both are in the same half of the day, else "11:30 AM – 12:30 PM".
        val sameHalf = is24h || (start.hour < 12) == (end.hour < 12)
        return if (sameHalf && endsToday) "${t(start, amPm = false)} – ${t(end)}" else "${t(start)} – $endText"
    }
    // Tomorrow (Alex): a bare "8:00 AM" when that time has already passed today, so it can only
    // mean tomorrow; "Tmrw 8:00 PM" when the same time is still to come today and could be misread.
    if (ChronoUnit.DAYS.between(today, day) == 1L) {
        val nowTime = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalTime()
        return if (start > nowTime) "Tmrw ${t(start)}" else t(start)
    }
    return "${dayName(day)} ${t(start)}"
}
