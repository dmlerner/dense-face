package com.denseface.nextevent

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EventsTest {
    private val zone = ZoneId.of("America/Los_Angeles")
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private fun allDay(d: String) = LocalDate.parse(d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private val now = ms("2026-11-15T11:20") // a Sunday

    private fun label(begin: String, end: String, is24h: Boolean = false) =
        whenLabel(Event("x", ms(begin), ms(end), false), now, zone, is24h, Locale.US)

    @Test fun today() = assertEquals("2:30 – 3:30 PM", label("2026-11-15T14:30", "2026-11-15T15:30"))
    @Test fun todayAcrossNoon() = assertEquals("11:30 AM – 12:30 PM", label("2026-11-15T11:30", "2026-11-15T12:30"))
    @Test fun inProgress() = assertEquals("now – 12:00 PM", label("2026-11-15T11:00", "2026-11-15T12:00"))
    // Now is 11:20: a tomorrow time that is still to come today gets "Tmrw"; one already past doesn't.
    @Test fun tomorrowLaterThanNow() = assertEquals("Tmrw 2:30 PM", label("2026-11-16T14:30", "2026-11-16T15:30"))
    @Test fun tomorrowEarlierThanNow() = assertEquals("8:00 AM", label("2026-11-16T08:00", "2026-11-16T09:00"))
    @Test fun tomorrowSameMinuteAsNow() = assertEquals("11:20 AM", label("2026-11-16T11:20", "2026-11-16T12:00"))
    @Test fun thisWeek() = assertEquals("Wed 9:05 AM", label("2026-11-18T09:05", "2026-11-18T10:00"))
    @Test fun later() = assertEquals("Nov 24 6:00 PM", label("2026-11-24T18:00", "2026-11-24T19:00"))
    @Test fun twentyFour() = assertEquals("14:30 – 15:30", label("2026-11-15T14:30", "2026-11-15T15:30", is24h = true))
    @Test fun tomorrow24() = assertEquals("Tmrw 14:30", label("2026-11-16T14:30", "2026-11-16T15:30", is24h = true))
    @Test fun tomorrowEarly24() = assertEquals("8:00", label("2026-11-16T08:00", "2026-11-16T09:00", is24h = true))

    @Test fun allDayTomorrow() = assertEquals(
        "Tomorrow, all day",
        whenLabel(Event("x", allDay("2026-11-16"), allDay("2026-11-17"), true), now, zone, false, Locale.US),
    )

    @Test fun pickPrefersTimedOverAllDay() {
        val birthday = Event("b", allDay("2026-11-15"), allDay("2026-11-16"), true)
        val dentist = Event("d", ms("2026-11-17T09:00"), ms("2026-11-17T10:00"), false)
        assertEquals(dentist, pickNext(listOf(birthday, dentist), now))
    }

    @Test fun pickSkipsEndedAndLongRunning() {
        val ended = Event("e", ms("2026-11-15T09:00"), ms("2026-11-15T10:00"), false)
        val workBlock = Event("w", ms("2026-11-15T09:00"), ms("2026-11-15T17:00"), false)
        val meeting = Event("m", ms("2026-11-15T13:00"), ms("2026-11-15T14:00"), false)
        assertEquals(meeting, pickNext(listOf(ended, workBlock, meeting), now))
        assertEquals(workBlock, pickNext(listOf(ended, workBlock), now))
    }

    @Test fun pickJustStarted() {
        val started = Event("s", ms("2026-11-15T11:15"), ms("2026-11-15T12:00"), false)
        val later = Event("l", ms("2026-11-15T13:00"), ms("2026-11-15T14:00"), false)
        assertEquals(started, pickNext(listOf(later, started), now))
    }

    // m5ph: in an event, show it (with time left) rather than the next one, however long ago it began.
    @Test fun pickCurrentOverNext() {
        val current = Event("c", ms("2026-11-15T10:30"), ms("2026-11-15T11:45"), false)
        val later = Event("l", ms("2026-11-15T13:00"), ms("2026-11-15T14:00"), false)
        assertEquals(current, pickNext(listOf(later, current), now))
    }

    @Test fun pickCurrentBackToBack() {
        val current = Event("c", ms("2026-11-15T11:00"), ms("2026-11-15T12:00"), false)
        val next = Event("n", ms("2026-11-15T12:00"), ms("2026-11-15T13:00"), false)
        assertEquals(current, pickNext(listOf(next, current), now))
    }

    @Test fun pickInnermostCurrent() {
        val workBlock = Event("w", ms("2026-11-15T09:00"), ms("2026-11-15T17:00"), false)
        val meeting = Event("m", ms("2026-11-15T11:00"), ms("2026-11-15T11:30"), false)
        assertEquals(meeting, pickNext(listOf(workBlock, meeting), now))
    }

    @Test fun minutesLeftInEvent() {
        assertEquals(25f, minutesLeft(Event("x", ms("2026-11-15T11:00"), ms("2026-11-15T11:45:59"), false), now))
        assertEquals(0f, minutesLeft(Event("x", ms("2026-11-15T13:00"), ms("2026-11-15T14:00"), false), now))
        assertEquals(0f, minutesLeft(Event("x", allDay("2026-11-15"), allDay("2026-11-16"), true), now))
    }

    @Test fun pickNothing() = assertNull(pickNext(emptyList(), now))

    @Test fun minutesUntilStart() {
        assertEquals(130f, minutesUntil(Event("x", ms("2026-11-15T13:30:59"), ms("2026-11-15T14:00"), false), now))
        assertEquals(0f, minutesUntil(Event("x", ms("2026-11-15T11:15"), ms("2026-11-15T12:00"), false), now))
        assertEquals(0f, minutesUntil(Event("x", allDay("2026-11-16"), allDay("2026-11-17"), true), now))
        assertEquals(525_600f, minutesUntil(Event("x", ms("2028-11-15T11:20"), ms("2028-11-15T12:00"), false), now))
    }
}
