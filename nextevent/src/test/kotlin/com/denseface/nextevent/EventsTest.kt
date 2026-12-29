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
    @Test fun inProgress() = assertEquals("11:00 AM – 12:00 PM", label("2026-11-15T11:00", "2026-11-15T12:00"))
    @Test fun inProgressSameHalf() = assertEquals("11:00 – 11:40 AM", label("2026-11-15T11:00", "2026-11-15T11:40"))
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

    private fun timed(b: String, e: String) = Event("x", ms(b), ms(e), false)

    @Test fun signedValueBeforeStart() {
        val e = timed("2026-11-15T13:30:59", "2026-11-15T14:30")
        assertEquals(130.98f, countdownValue(e, now), 0.01f)
        assertEquals(-59.02f, countdownMin(e), 0.01f) // 59 min 1 s long
    }

    @Test fun signedValueGoesNegativeAfterStart() {
        val e = timed("2026-11-15T11:00", "2026-11-15T11:45:59") // began 20 min ago, 45 min long
        assertEquals(-20f, countdownValue(e, now), 0.001f)
        assertEquals(-45.98f, countdownMin(e), 0.01f)
        assertEquals(25f, Math.floor((countdownValue(e, now) - countdownMin(e)).toDouble()).toFloat()) // the "25m left" drawn
    }

    @Test fun signedValueClampedToRange() {
        val longAgo = timed("2026-11-15T09:00", "2026-11-15T10:00") // already over: clamp to min
        assertEquals(-60f, countdownValue(longAgo, now), 0.001f)
        assertEquals(525_600f, countdownValue(timed("2028-11-15T11:20", "2028-11-15T12:00"), now))
    }

    @Test fun valueSignSeparatesNotBegunFromBegun() {
        val soon = timed("2026-11-15T11:20:30", "2026-11-15T12:20") // begins in 30 s: positive, below 1
        val just = timed("2026-11-15T11:19:30", "2026-11-15T12:20") // began 30 s ago: negative
        assert(countdownValue(soon, now) > 0f && countdownValue(soon, now) < 1f)
        assert(countdownValue(just, now) < 0f)
    }

    @Test fun signedValueAllDayIsZero() {
        val e = Event("x", allDay("2026-11-16"), allDay("2026-11-17"), true)
        assertEquals(0f, countdownValue(e, now))
        assertEquals(0f, countdownMin(e))
    }

    @Test fun boundaryIsNextStartOrEnd() {
        val block = timed("2026-11-15T09:00", "2026-11-15T17:00")
        val meeting = timed("2026-11-15T11:40", "2026-11-15T12:10")
        assertEquals(ms("2026-11-15T11:40") + 1000, nextBoundary(listOf(block, meeting), now))
        assertEquals(ms("2026-11-15T17:00") + 1000, nextBoundary(listOf(block), now))
        assertNull(nextBoundary(listOf(Event("x", allDay("2026-11-16"), allDay("2026-11-17"), true)), now))
        assertNull(nextBoundary(emptyList(), now))
    }

    @Test fun pickNothing() = assertNull(pickNext(emptyList(), now))
}
