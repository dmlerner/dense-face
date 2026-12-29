package com.denseface.nextevent

import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickAlarmTest {
    private val zone = ZoneId.of("America/Los_Angeles")
    private fun now(s: String) = ZonedDateTime.of(LocalDateTime.parse(s), zone)
    private fun next(t: String, n: String) = QuickAlarm.nextOccurrence(LocalTime.parse(t), now(n)).toString()

    @Test fun laterToday() = assertEquals("2026-12-04T23:30", next("23:30", "2026-12-04T14:00"))
    @Test fun earlierIsTomorrow() = assertEquals("2026-12-05T07:00", next("07:00", "2026-12-04T23:10"))
    @Test fun currentMinuteIsTomorrow() = assertEquals("2026-12-05T14:00", next("14:00", "2026-12-04T14:00:30"))
    @Test fun nextMinuteIsToday() = assertEquals("2026-12-04T14:01", next("14:01", "2026-12-04T14:00:59"))
    @Test fun midnight() = assertEquals("2026-12-05T00:00", next("00:00", "2026-12-04T22:00"))

    /** Spring forward (2027-03-14 PT): 2:30 doesn't exist, so it rings at 3:30, never skips a day. */
    @Test fun dstGap() {
        val at = QuickAlarm.nextOccurrence(LocalTime.of(2, 30), now("2027-03-14T01:00"))
        assertEquals("2027-03-14T02:30", at.toString())
        assertEquals("2027-03-14T03:30-07:00", java.time.Instant.ofEpochMilli(QuickAlarm.epochMs(at, zone)).atZone(zone).toOffsetDateTime().toString())
    }

    @Test fun defaultPickerTimeTruncatesToMinute() =
        assertEquals(LocalTime.of(14, 23), QuickAlarm.defaultPickerTime(LocalTime.of(14, 23, 45, 123_000_000)))

    @Test fun untilLabels() {
        assertEquals("in <1m", QuickAlarm.untilLabel(0, 59_000))
        assertEquals("in 25m", QuickAlarm.untilLabel(0, 25 * 60_000L))
        assertEquals("in 7h 12m", QuickAlarm.untilLabel(0, (7 * 60 + 12) * 60_000L))
    }

    private fun a(s: String, n: Int = 0) = QuickAlarm.Alarm(LocalDateTime.parse(s), n)

    @Test fun encodeDecodeKeepsOrderAndCounts() {
        val list = listOf(a("2026-12-05T09:30", 1), a("2026-12-05T07:00"))
        assertEquals("2026-12-05T07:00,0;2026-12-05T09:30,1", QuickAlarm.encode(list))
        assertEquals(list.sortedBy { it.at }, QuickAlarm.decode(QuickAlarm.encode(list)))
    }

    @Test fun decodeEmptyAndJunk() {
        assertEquals(emptyList<QuickAlarm.Alarm>(), QuickAlarm.decode(null))
        assertEquals(emptyList<QuickAlarm.Alarm>(), QuickAlarm.decode(""))
        assertEquals(listOf(a("2026-12-05T07:00")), QuickAlarm.decode("junk;2026-12-05T07:00"))
    }

    @Test fun addKeepsOthers() =
        assertEquals(listOf(a("2026-12-05T07:00"), a("2026-12-05T08:00")), QuickAlarm.add(listOf(a("2026-12-05T08:00")), a("2026-12-05T07:00")))

    @Test fun addSameMinuteReplaces() =
        assertEquals(listOf(a("2026-12-05T07:00:20", 2)), QuickAlarm.add(listOf(a("2026-12-05T07:00")), a("2026-12-05T07:00:20", 2)))

    @Test fun splitDue() {
        val list = listOf(a("2026-12-05T07:00"), a("2026-12-05T07:00:30"), a("2026-12-05T09:00"))
        val now = QuickAlarm.epochMs(LocalDateTime.parse("2026-12-05T07:00:30"), zone)
        val (due, rest) = QuickAlarm.splitDue(list, now, zone)
        assertEquals(list.take(2), due)
        assertEquals(list.drop(2), rest)
    }
}
