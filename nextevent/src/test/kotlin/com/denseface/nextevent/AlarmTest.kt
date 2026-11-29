package com.denseface.nextevent

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class AlarmTest {
    private val zone = ZoneId.of("America/Los_Angeles")
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    @Test fun morning() = assertEquals("6:15AM", NextAlarmService.timeLabel(ms("2026-11-27T06:15"), zone, false))
    @Test fun noon() = assertEquals("12:59PM", NextAlarmService.timeLabel(ms("2026-11-27T12:59"), zone, false))
    @Test fun twentyFour() = assertEquals("18:05", NextAlarmService.timeLabel(ms("2026-11-27T18:05"), zone, true))
}
