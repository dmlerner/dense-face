package com.denseface.mandel

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import kotlin.math.hypot
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.Executors
import kotlin.math.pow

/**
 * Steps over time (magic-todo qkre). Tapping the face's seated / walk readout (Dense 6.0) opens it:
 * WFF's Launch with a package name starts the package's launch activity, which Android picks from
 * CATEGORY_INFO before CATEGORY_LAUNCHER, so this (INFO only) wins over the viewer.
 *
 * Opens on today. Tap − / + beside the total (or turn the crown, or pinch) to zoom from 1-minute bars
 * out to a year of weekly bars; tap a bar to zoom in on it; drag to move through time; double-tap the
 * chart to come back to today. Bars are steps per bin, the orange line
 * a trailing moving average sized to the zoom. Swipe right at the oldest data (or press back) closes.
 * No chart library: none found handles a watch crown or re-bins from minutes to a year (see README).
 */
class StepsActivity : Activity() {
    private lateinit var view: StepsView
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var days: MutableMap<LocalDate, IntArray>? = null
    private val tick = object : Runnable {
        override fun run() { refresh(); main.postDelayed(this, 30_000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Moved.start(applicationContext)
        view = StepsView(this)
        setContentView(view)
        view.requestFocus()  // rotary events go to the focused view
    }

    override fun onResume() { super.onResume(); main.post(tick) }
    override fun onPause() { super.onPause(); main.removeCallbacks(tick) }
    override fun onDestroy() { super.onDestroy(); io.shutdown() }

    /** Crown turns that reach the activity (the view lost focus) still zoom. */
    override fun onGenericMotionEvent(e: MotionEvent) = view.onGenericMotionEvent(e) || super.onGenericMotionEvent(e)

    private fun refresh() {
        val app = applicationContext
        io.execute {
            val today = LocalDate.now()
            val d = days?.takeIf { it.containsKey(today) }
                ?: StepLog.days(app, today.minusDays(HISTORY_DAYS)).toMutableMap().also { days = it }
            d[today] = StepLog.today(app)
            val series = StepSeries.of(d, today)
            val now = series.minuteOf(LocalDateTime.now())
            main.post { view.set(series, now, today) }
        }
    }

    companion object {
        /** Days loaded into memory: the zoom's widest is 400 days; 8 bytes a minute, ~9 MB. */
        const val HISTORY_DAYS = 800L
    }
}

class StepsView(c: Context) : View(c) {
    private var series: StepSeries? = null
    private var vp: StepViewport? = null
    private var today = LocalDate.now()

    init { isFocusable = true; isFocusableInTouchMode = true }

    fun set(s: StepSeries, nowMin: Long, today: LocalDate) {
        val first = series == null || vp == null || s.firstDay != series!!.firstDay
        series = s; this.today = today
        val v = vp
        if (first || v == null) vp = StepViewport.today(s, nowMin)
        else {
            val atNow = v.end >= v.now - 0.5
            v.now = maxOf(v.now, nowMin + 1.0)
            if (atNow) v.start = v.now - v.span  // follow the present
            v.clamp()
        }
        invalidate()
    }

    private fun home() { series?.let { s -> vp = StepViewport.today(s, s.minuteOf(LocalDateTime.now())); invalidate() } }

    // Chart area, in px; set in onDraw.
    private var x0 = 0f; private var x1 = 1f

    private fun minuteAt(x: Float): Double { val v = vp!!; return v.start + (x - x0) / (x1 - x0) * v.span }

    /** The − (-1) / + (1) button under a touch, or 0. Hit circles are wider than the drawn ones. */
    private fun buttonAt(e: MotionEvent): Int {
        val s = width / 480f
        fun on(cx: Float) = hypot(e.x - cx * s, e.y - BTN_Y * s) <= BTN_HIT * s
        return if (on(BTN_OUT_X)) -1 else if (on(BTN_IN_X)) 1 else 0
    }

    private fun press(dir: Int) { vp?.let { it.step(dir, it.pivot()); invalidate() } }

    private val scale = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            vp?.zoom(d.scaleFactor.toDouble(), minuteAt(d.focusX)); invalidate(); return true
        }
    })
    private val gestures = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            val v = vp ?: return false
            if (scale.isInProgress) return true
            v.pan(dx / (x1 - x0) * v.span); invalidate(); return true
        }
        // A button acts on touch-up, so quick repeated taps each count (the second of a fast pair
        // arrives as a double tap); a tap on the chart waits to be sure it isn't a double tap.
        override fun onSingleTapUp(e: MotionEvent): Boolean { val b = buttonAt(e); if (b != 0) press(b); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            val b = buttonAt(e); if (b != 0) press(b) else home(); return true
        }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val v = vp ?: return true
            if (buttonAt(e) == 0 && e.x in x0..x1 && e.y > 160 * width / 480f) { v.step(1, minuteAt(e.x)); invalidate() }
            return true
        }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scale.onTouchEvent(e); gestures.onTouchEvent(e); return true
    }

    /** The system's swipe-to-dismiss asks this first: pan while there is older data, close after. */
    override fun canScrollHorizontally(direction: Int) = vp?.canPan(direction) ?: false

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_SCROLL && e.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
            val v = vp ?: return true
            val turn = -e.getAxisValue(MotionEvent.AXIS_SCROLL)  // clockwise = zoom in
            v.zoom(ZOOM_PER_DETENT.pow(turn.toDouble()), v.pivot()); invalidate(); return true
        }
        return super.onGenericMotionEvent(e)
    }

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT; textAlign = Paint.Align.CENTER }
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BAR }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LINE; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val grid = Paint().apply { color = GRID }
    private val btn = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    override fun onDraw(cv: Canvas) {
        cv.drawColor(Color.BLACK)
        val s = width / 480f
        val ser = series ?: return
        val v = vp ?: return
        val bins = StepBins.of(ser, v)
        val total = ser.sum(kotlin.math.ceil(v.start).toLong(), v.end.toLong())
        text.textSize = 26 * s; text.color = DIM
        cv.drawText(StepTicks.range(ser, v, today), width / 2f, 78 * s, text)
        text.textSize = 56 * s; text.color = TEXT
        val totalText = "%,d".format(total)
        val room = (BTN_IN_X - BTN_OUT_X - 2 * BTN_R - 24) * s  // clear of both buttons
        val w = text.measureText(totalText)
        if (w > room) text.textSize *= room / w  // a year's 8-digit total
        cv.drawText(totalText, width / 2f, 138 * s, text)
        drawButton(cv, s, BTN_OUT_X, -1, v.span > StepViewport.MAX_SPAN - 1)
        drawButton(cv, s, BTN_IN_X, 1, v.span < StepViewport.MIN_SPAN + 1)

        x0 = 64 * s; x1 = 416 * s
        val y0 = 172 * s; val y1 = 352 * s
        cv.drawLine(x0, y1, x1, y1, grid)
        val ppm = (x1 - x0) / v.span  // px per minute
        fun x(m: Double) = (x0 + (m - v.start) * ppm).toFloat()
        val top = bins.max.coerceAtLeast(1)
        val bw = bins.bin * ppm
        val gap = if (bw > 4) bw * 0.12 else 0.0
        cv.save(); cv.clipRect(x0, y0 - 4 * s, x1, y1 + 1)
        bins.bars.forEachIndexed { i, n ->
            if (n > 0) {
                val b = (bins.firstStart + i * bins.bin).toDouble()
                cv.drawRect(x(b) + gap.toFloat(), y1 - (y1 - y0) * n / top, x(b + bins.bin) - gap.toFloat(), y1, bar)
            }
        }
        line.strokeWidth = 3 * s
        val p = Path()
        var started = false
        bins.avg.forEachIndexed { i, a ->
            val mid = bins.firstStart + (i + 0.5) * bins.bin
            if (mid > v.now + bins.bin / 2.0) return@forEachIndexed  // nothing to average in the future
            val px = x(mid); val py = (y1 - (y1 - y0) * a / top).toFloat()
            if (started) p.lineTo(px, py) else { p.moveTo(px, py); started = true }
        }
        cv.drawPath(p, line)
        cv.restore()

        text.textSize = 20 * s; text.color = DIM
        text.textAlign = Paint.Align.LEFT
        cv.drawText("%,d / %s".format(bins.bars.maxOrNull() ?: 0, StepBins.label(bins.bin)), x0, y0 - 10 * s, text)
        text.textAlign = Paint.Align.CENTER
        for ((m, label) in StepTicks.of(ser, v)) {
            val tx = x(m.toDouble())
            if (tx < x0 - 1 || tx > x1 + 1) continue
            cv.drawLine(tx, y1, tx, y1 + 6 * s, grid)
            cv.drawText(label, tx, y1 + 30 * s, text)
        }
        text.textSize = 18 * s
        text.color = LINE
        cv.drawText("— %s avg".format(StepBins.label(bins.bin * bins.avgBins)), width / 2f, 400 * s, text)
    }

    /** A ring with − or +; dim at the end of the zoom range. */
    private fun drawButton(cv: Canvas, s: Float, cx: Float, dir: Int, atLimit: Boolean) {
        btn.color = if (atLimit) GRID else DIM; btn.strokeWidth = 2 * s
        cv.drawCircle(cx * s, BTN_Y * s, BTN_R * s, btn)
        btn.color = if (atLimit) GRID else TEXT; btn.strokeWidth = 4 * s
        val h = BTN_R * 0.45f * s
        cv.drawLine(cx * s - h, BTN_Y * s, cx * s + h, BTN_Y * s, btn)
        if (dir > 0) cv.drawLine(cx * s, BTN_Y * s - h, cx * s, BTN_Y * s + h, btn)
    }

    companion object {
        /** Zoom buttons either side of the total, in 480-px units; the round screen leaves room there. */
        const val BTN_Y = 120f
        const val BTN_OUT_X = 74f
        const val BTN_IN_X = 406f
        const val BTN_R = 28f
        const val BTN_HIT = 50f
        const val TEXT = 0xFFE0E0E0.toInt()
        const val DIM = 0xFF9E9E9E.toInt()
        const val BAR = 0xFF4FA3E0.toInt()
        const val LINE = 0xFFFFB74D.toInt()
        const val GRID = 0xFF424242.toInt()
        /** Zoom per crown detent (AXIS_SCROLL is about ±1 per detent on Wear). */
        const val ZOOM_PER_DETENT = 1.25
    }
}
