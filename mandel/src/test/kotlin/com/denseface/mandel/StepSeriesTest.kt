package com.denseface.mandel

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StepSeriesTest {
    private val d0 = LocalDate.of(2026, 12, 15)  // a Tuesday
    private fun day(vararg at: Pair<Int, Int>) = IntArray(StepLog.BUCKETS).also { a -> at.forEach { (m, n) -> a[m] = n } }

    @Test fun oldFiveMinuteFilesSpreadOverTheirMinutes() {
        val v = StepLog.parse(List(288) { if (it == 1) 12 else 0 }.joinToString(","))
        assertEquals(1440, v.size)
        assertEquals(listOf(3, 3, 2, 2, 2), (5 until 10).map { v[it] })
        assertEquals(12, v.sum())
        assertEquals(7, StepLog.parse(List(1440) { if (it == 100) 7 else 0 }.joinToString(","))[100])
    }

    @Test fun seriesSumsAcrossDaysAndGaps() {
        val s = StepSeries.of(mapOf(d0 to day(600 to 10), d0.plusDays(2) to day(0 to 5)), d0.plusDays(2))
        assertEquals(3 * 1440, s.size)
        assertEquals(15L, s.sum(0, s.size.toLong()))
        assertEquals(10L, s.sum(600, 601)); assertEquals(0L, s.sum(-50, 600))
        assertEquals(LocalDateTime.of(2026, 12, 17, 0, 0), s.timeOf(2880))
        assertEquals(2880L, s.minuteOf(LocalDateTime.of(2026, 12, 17, 0, 0)))
    }

    @Test fun opensOnTodayFromSixAm() {
        val s = StepSeries.of(mapOf(d0 to day()), d0)
        val v = StepViewport.today(s, 14 * 60 + 10L)
        assertEquals(360.0, v.start, 0.0); assertEquals(14 * 60 + 11.0, v.end, 0.0)
        val early = StepViewport.today(StepSeries.of(mapOf(d0 to day(190 to 4)), d0), 4 * 60L)
        assertEquals(180.0, early.start, 0.0); assertEquals(360.0, early.end, 0.0)  // 3 h minimum
    }

    @Test fun zoomKeepsAnchorAndLimits() {
        val v = StepViewport(0.0, 1440.0, 5 * 1440.0)
        v.zoom(2.0, 720.0)
        assertEquals(360.0, v.start, 1e-9); assertEquals(720.0, v.span, 1e-9)
        v.zoom(1000.0, 500.0); assertEquals(StepViewport.MIN_SPAN, v.span, 0.0)
        v.zoom(1e-6, 500.0); assertEquals(StepViewport.MAX_SPAN, v.span, 0.0)
        assertEquals(v.now, v.end, 1e-9)  // wider than the data: pinned to now
        assertFalse(v.canPan(-1)); assertFalse(v.canPan(1))
    }

    @Test fun buttonsStepThroughLevels() {
        val v = StepViewport(1000.0 * 1440 - 500, 500.0, 1000.0 * 1440)  // last 8h20m: between 6 h and 12 h
        v.step(1, v.pivot()); assertEquals(360.0, v.span, 1e-9); assertEquals(v.now, v.end, 1e-9)
        v.step(-1, v.pivot()); assertEquals(720.0, v.span, 1e-9)
        v.step(-1, v.pivot()); assertEquals(1440.0, v.span, 1e-9)
        repeat(20) { v.step(-1, v.pivot()) }; assertEquals(StepViewport.MAX_SPAN, v.span, 0.0)
        repeat(20) { v.step(1, v.pivot()) }; assertEquals(StepViewport.MIN_SPAN, v.span, 0.0)
        val past = StepViewport(1440.0, 1440.0, 10 * 1440.0)  // a day in the past: zooms about its middle
        past.step(1, past.pivot()); assertEquals(720.0, past.span, 1e-9); assertEquals(1440.0 + 360, past.start, 1e-9)
    }

    @Test fun panStopsAtDataStartAndNow() {
        val v = StepViewport(1440.0, 720.0, 3 * 1440.0)
        v.pan(-10_000.0); assertEquals(0.0, v.start, 0.0); assertFalse(v.canPan(-1)); assertTrue(v.canPan(1))
        v.pan(1e9); assertEquals(v.now, v.end, 1e-9); assertFalse(v.canPan(1))
    }

    @Test fun binSizeFollowsZoom() {
        assertEquals(1L, StepBins.binFor(20.0)); assertEquals(1L, StepBins.binFor(60.0))
        assertEquals(15L, StepBins.binFor(9 * 60.0))
        assertEquals(1440L, StepBins.binFor(30 * 1440.0)); assertEquals(10080L, StepBins.binFor(365 * 1440.0))
    }

    @Test fun barsAndTrailingAverage() {
        val s = StepSeries.of(mapOf(d0 to day(0 to 60, 60 to 120, 120 to 0, 180 to 30)), d0)
        val b = StepBins.of(s, StepViewport(0.0, 240.0, 1440.0))  // 240 / 5 = 48 bars of 5 min
        assertEquals(5L, b.bin); assertEquals(48, b.bars.size)
        assertEquals(60L, b.bars[0]); assertEquals(120L, b.bars[12])
        assertEquals(12, b.avgBins)
        assertEquals(60.0, b.avg[0], 1e-9)          // only one bin of data so far
        assertEquals(60.0 / 12, b.avg[11], 1e-9)    // the hour 0:00-1:00
        assertEquals(120.0 / 12, b.avg[23], 1e-9)   // 1:00-2:00
    }

    @Test fun weekBinsStartMonday() {
        val s = StepSeries.of(mapOf(d0 to day(), d0.plusDays(30) to day()), d0.plusDays(30))
        val b = StepBins.of(s, StepViewport(0.0, 31 * 1440.0, 31 * 1440.0).also { it.span = 400.0 * 1440; it.clamp() })
        assertEquals(10080L, b.bin)
        assertEquals(java.time.DayOfWeek.MONDAY, s.timeOf(b.firstStart).dayOfWeek)
    }

    @Test fun ticksAndLabels() {
        val s = StepSeries.of(mapOf(d0 to day()), d0.plusDays(400))
        val hours = StepTicks.of(s, StepViewport(360.0, 8 * 60.0, 1e9))
        assertEquals(listOf("6a", "8a", "10a", "12p", "2p"), hours.map { it.second })
        assertEquals(listOf("Wed 16", "6a"), StepTicks.of(s, StepViewport(1440.0, 1440.0, 1e9)).map { it.second }.take(2))
        val year =StepTicks.of(s, StepViewport(0.0, 365 * 1440.0, 1e9))
        assertTrue(year.map { it.second }.contains("2027"))
        assertEquals("Today", StepTicks.range(s, StepViewport(360.0, 60.0, 1e9), d0))
        assertEquals("Dec 15 – 21", StepTicks.range(s, StepViewport(0.0, 7 * 1440.0, 1e9), d0.plusDays(30)))
        assertEquals("1h", StepBins.label(60)); assertEquals("1w", StepBins.label(7 * 1440)); assertEquals("15m", StepBins.label(15))
    }
}
