package com.denseface.mandel

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Every logged minute as one array, minute 0 = midnight of [firstDay] (wall clock: each day is 1440
 * minutes, DST ignored), with prefix sums so any range sums in O(1). Pure; [StepsView] draws it.
 */
class StepSeries(val firstDay: LocalDate, minutes: IntArray) {
    val size = minutes.size
    private val prefix = LongArray(minutes.size + 1).also { p -> minutes.forEachIndexed { i, v -> p[i + 1] = p[i] + v } }

    /** Steps in minutes [from, to), clamped to the series. */
    fun sum(from: Long, to: Long): Long {
        val a = from.coerceIn(0, size.toLong()).toInt(); val b = to.coerceIn(0, size.toLong()).toInt()
        return if (b <= a) 0 else prefix[b] - prefix[a]
    }

    fun timeOf(minute: Long): LocalDateTime = firstDay.atStartOfDay().plusMinutes(minute)
    fun minuteOf(t: LocalDateTime): Long = java.time.Duration.between(firstDay.atStartOfDay(), t).toMinutes()

    companion object {
        const val DAY = 1440L

        /** [days] from StepLog.days; missing days are zeros; runs through [today]. */
        fun of(days: Map<LocalDate, IntArray>, today: LocalDate): StepSeries {
            val first = days.keys.minOrNull()?.takeIf { it <= today } ?: today
            val n = (java.time.temporal.ChronoUnit.DAYS.between(first, today) + 1).toInt()
            val all = IntArray(n * DAY.toInt())
            days.forEach { (d, v) ->
                val i = java.time.temporal.ChronoUnit.DAYS.between(first, d).toInt()
                if (i in 0 until n) v.copyInto(all, i * DAY.toInt(), 0, min(v.size, DAY.toInt()))
            }
            return StepSeries(first, all)
        }
    }
}

/**
 * The visible window, in series minutes: [start, start + span). [now] is the right limit (you can't
 * pan into the future); the left limit is the series start, unless the window is wider than all the
 * data, in which case it sits against [now]. Zoom runs from [MIN_SPAN] (20 one-minute bars) to
 * [MAX_SPAN] (400 days).
 */
class StepViewport(var start: Double, var span: Double, var now: Double) {
    val end get() = start + span

    fun zoom(factor: Double, anchor: Double) {   // factor > 1 zooms in; anchor = minute kept in place
        val s = (span / factor).coerceIn(MIN_SPAN, MAX_SPAN)
        start = anchor - (anchor - start) * s / span
        span = s
        clamp()
    }

    fun pan(minutes: Double) { start += minutes; clamp() }

    /**
     * One step of the +/- buttons (magic-todo ekq3, instead of pinching): to the next of [LEVELS]
     * narrower (dir > 0) or wider (dir < 0) than now, keeping [anchor] in place.
     */
    fun step(dir: Int, anchor: Double) {
        val to = if (dir > 0) LEVELS.lastOrNull { it < span * 0.99 } ?: MIN_SPAN
                 else LEVELS.firstOrNull { it > span * 1.01 } ?: MAX_SPAN
        zoom(span / to, anchor)
    }

    /** Where a button or crown zoom pivots: on now while the window shows the present, else its middle. */
    fun pivot() = if (end >= now - 0.5) now else start + span / 2

    /** Whether the window can move toward the past (-1) or the future (+1). */
    fun canPan(dir: Int) = if (dir < 0) start > lowest() + 0.5 else start < now - span - 0.5

    fun clamp() {
        span = span.coerceIn(MIN_SPAN, MAX_SPAN)
        start = start.coerceIn(lowest(), now - span)
    }

    private fun lowest() = min(0.0, now - span)

    companion object {
        const val MIN_SPAN = 20.0
        const val MAX_SPAN = 400.0 * 1440

        /** Button zoom stops: 30 min, 1 h, 3 h, 6 h, 12 h, 1 d, 3 d, 1 w, 2 w, 1 mo, 3 mo, 6 mo, 1 y, 400 d. */
        val LEVELS = doubleArrayOf(30.0, 60.0, 180.0, 360.0, 720.0, 1440.0, 3 * 1440.0, 7 * 1440.0, 14 * 1440.0,
            30 * 1440.0, 91 * 1440.0, 182 * 1440.0, 365 * 1440.0, MAX_SPAN)

        /** Today from 6 a.m. (earlier if there were steps before then) to now, at least 3 h. */
        fun today(series: StepSeries, nowMin: Long): StepViewport {
            val day0 = nowMin / StepSeries.DAY * StepSeries.DAY
            var first = day0 + 6 * 60
            for (m in day0 until day0 + 6 * 60) if (series.sum(m, m + 1) > 0) { first = m / 60 * 60; break }
            val end = max(nowMin + 1.0, first + 180.0)
            return StepViewport(first.toDouble(), end - first, end)
        }
    }
}

/**
 * Bars for a window: the bin size is the smallest of [SIZES] that keeps it to [MAX_BARS] bars; bins
 * are aligned to the clock (and weeks to Mondays). [avg] is a trailing moving average over the last
 * [avgBins] bins (in steps per bin, so it overlays the bars), in a window sized to the zoom
 * ([AVG] says which: 15 one-minute bars, 1 h of 5-min bars, ..., 7 days of day bars).
 */
data class StepBins(val bin: Long, val firstStart: Long, val bars: List<Long>, val avg: List<Double>, val avgBins: Int) {
    val max get() = max(bars.maxOrNull() ?: 0L, (avg.maxOrNull() ?: 0.0).toLong())

    companion object {
        val SIZES = longArrayOf(1, 5, 15, 30, 60, 180, 360, 1440, 10080)
        private val AVG = mapOf(1L to 15, 5L to 12, 15L to 8, 30L to 8, 60L to 6, 180L to 8, 360L to 4, 1440L to 7, 10080L to 4)
        const val MAX_BARS = 60

        fun binFor(span: Double) = SIZES.firstOrNull { span / it <= MAX_BARS } ?: SIZES.last()

        /** Week bins start on Monday: the minute offset of the first Monday from the series start. */
        fun offset(bin: Long, series: StepSeries): Long =
            if (bin < 10080) 0 else ((DayOfWeek.MONDAY.value - series.firstDay.dayOfWeek.value + 7) % 7) * StepSeries.DAY

        fun of(series: StepSeries, v: StepViewport): StepBins {
            val bin = binFor(v.span)
            val off = offset(bin, series)
            val first = floor((v.start - off) / bin).toLong() * bin + off
            val n = ((v.end - first) / bin).let { kotlin.math.ceil(it).toInt() }.coerceAtLeast(1)
            val w = AVG[bin] ?: 7
            val dataBin = Math.floorDiv(-off, bin) * bin + off  // the bin holding minute 0
            val bars = (0 until n).map { series.sum(first + it * bin, first + (it + 1) * bin) }
            val avg = (0 until n).map { i ->
                val endB = first + (i + 1) * bin
                val fromB = max(endB - w * bin, dataBin)  // bins before the log started aren't zeros
                val bins = ((endB - fromB) / bin).coerceAtLeast(1)
                series.sum(fromB, endB).toDouble() / bins
            }
            return StepBins(bin, first, bars, avg, w)
        }

        fun label(minutes: Long): String = when {
            minutes % 10080 == 0L -> "${minutes / 10080}w"
            minutes % 1440 == 0L -> "${minutes / 1440}d"
            minutes % 60 == 0L -> "${minutes / 60}h"
            else -> "${minutes}m"
        }
    }
}

/** X-axis ticks for a window: about four, at round clock times, days or month starts. */
object StepTicks {
    private val STEPS = longArrayOf(5, 10, 15, 30, 60, 120, 180, 360, 720, 1440, 2880, 10080)

    /** (minute, label) pairs inside [v]. */
    fun of(series: StepSeries, v: StepViewport): List<Pair<Long, String>> {
        val step = STEPS.firstOrNull { v.span / it <= 4.5 }
        if (step == null) {  // months (every 1, 2, 3 or 6 so there are at most ~5)
            val months = v.span / (30.4 * 1440)
            val every = listOf(1, 2, 3, 6, 12).first { months / it <= 5 }
            var t = series.timeOf(v.start.toLong()).toLocalDate().withDayOfMonth(1).plusMonths(1)
            while ((t.monthValue - 1) % every != 0) t = t.plusMonths(1)
            val out = mutableListOf<Pair<Long, String>>()
            while (true) {
                val m = series.minuteOf(t.atStartOfDay())
                if (m > v.end) break
                out += m to (if (t.monthValue == 1) "${t.year}" else MONTHS[t.monthValue - 1])
                t = t.plusMonths(every.toLong())
            }
            return out
        }
        val off = StepBins.offset(step, series)
        var m = kotlin.math.ceil((v.start - off) / step).toLong() * step + off
        val out = mutableListOf<Pair<Long, String>>()
        while (m <= v.end) { out += m to label(series.timeOf(m), step); m += step }
        return out
    }

    fun label(t: LocalDateTime, step: Long): String = when {
        step < 1440 && t.hour == 0 && t.minute == 0 -> label(t, 1440)  // midnight names the day
        step >= 1440 -> if (step >= 10080 || t.dayOfMonth == 1) "${MONTHS[t.monthValue - 1]} ${t.dayOfMonth}" else
            "${t.dayOfWeek.name.take(1)}${t.dayOfWeek.name.substring(1, 3).lowercase()} ${t.dayOfMonth}"
        else -> clock(t.hour, t.minute)
    }

    fun clock(h: Int, m: Int): String {
        val hh = (h + 11) % 12 + 1; val ap = if (h < 12) "a" else "p"
        return if (m == 0) "$hh$ap" else "$hh:%02d$ap".format(m)
    }

    /** The header: what the window covers, e.g. "Today", "Mon Dec 14", "Dec 9 – 16", "Dec 2026 – Mar 2027". */
    fun range(series: StepSeries, v: StepViewport, today: LocalDate): String {
        val a = series.timeOf(v.start.toLong()).toLocalDate()
        val b = series.timeOf(v.end.toLong() - 1).toLocalDate()
        fun day(d: LocalDate) = if (d == today) "Today" else
            "${d.dayOfWeek.name.take(1)}${d.dayOfWeek.name.substring(1, 3).lowercase()} ${MONTHS[d.monthValue - 1]} ${d.dayOfMonth}"
        return when {
            a == b -> day(a)
            v.span > 120 * 1440 -> "${MONTHS[a.monthValue - 1]} ${a.year} – ${MONTHS[b.monthValue - 1]} ${b.year}"
            a.month == b.month -> "${MONTHS[a.monthValue - 1]} ${a.dayOfMonth} – ${b.dayOfMonth}"
            else -> "${MONTHS[a.monthValue - 1]} ${a.dayOfMonth} – ${MONTHS[b.monthValue - 1]} ${b.dayOfMonth}"
        }
    }

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
}
