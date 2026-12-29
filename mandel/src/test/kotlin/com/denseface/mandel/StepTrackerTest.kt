package com.denseface.mandel

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class StepTrackerTest {
    private val d1 = LocalDate.of(2026, 12, 15)
    private val d2 = d1.plusDays(1)
    private val boot = 1_000_000L

    @Test fun firstSampleIsBaselineOnly() {
        val t = StepTracker(-1, 0, d1, IntArray(StepLog.BUCKETS))
        t.add(d1, 100, 5000, boot)
        assertEquals(0, t.buckets.sum())
        t.add(d1, 100, 5012, boot)
        t.add(d1, 101, 5020, boot)
        assertEquals(12, t.buckets[100]); assertEquals(8, t.buckets[101])
    }

    @Test fun restartSameBootCountsTheGap() {
        val t = StepTracker(5000, boot, d1, IntArray(StepLog.BUCKETS))
        t.add(d1, 120, 5300, boot + 60_000)  // clock drift within 2 min is the same boot
        assertEquals(300, t.buckets[120])
    }

    @Test fun rebootCountsFromZero() {
        val t = StepTracker(5000, boot, d1, IntArray(StepLog.BUCKETS))
        t.add(d1, 120, 40, boot + 3_600_000)
        assertEquals(40, t.buckets[120])
        val u = StepTracker(5000, boot, d1, IntArray(StepLog.BUCKETS))
        u.add(d1, 120, 30, boot)  // counter went down: rebooted too
        assertEquals(30, u.buckets[120])
    }

    @Test fun dayRollsOver() {
        val t = StepTracker(100, boot, d1, IntArray(StepLog.BUCKETS))
        t.add(d1, 287, 110, boot)
        t.add(d2, 0, 125, boot)
        assertEquals(10, t.previous!![287])
        assertEquals(15, t.buckets[0]); assertEquals(15, t.buckets.sum())
        assertEquals(d2, t.day)
        t.add(d1, 287, 130, boot)  // late sample from yesterday: dropped, count still tracked
        assertEquals(15, t.buckets.sum())
        t.add(d2, 1, 131, boot)
        assertEquals(1, t.buckets[1])
    }

    @Test fun bucketOfIsTheMinute() {
        val ms = java.time.ZonedDateTime.of(2026, 12, 15, 13, 47, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(13 * 60 + 47, StepLog.bucketOf(ms, ZoneOffset.UTC))
    }
}
