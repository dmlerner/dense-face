package com.denseface.mandel

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView

object Settings {
    val RATES = listOf("smooth" to "Smooth (10 fps)", "second" to "Every second", "minute" to "Every minute", "still" to "Still (one per wake)")
    val SPEEDS = listOf(1.0 to "1 s per 2x", 2.0 to "2 s per 2x", 5.0 to "5 s per 2x", 20.0 to "20 s per 2x", 60.0 to "1 min per 2x", 600.0 to "10 min per 2x")

    /** Which set the background shows (magic-todo 00mm: Julia is the default since mandel 1.7). */
    val SETS = listOf(true to "Julia (morphing)", false to "Mandelbrot (dive)")
    fun julia(c: Context) = prefs(c).getBoolean("julia", true)

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("mandel", Context.MODE_PRIVATE)
    fun rate(c: Context) = prefs(c).getString("rate", "smooth")!!
    fun secPerOctave(c: Context) = prefs(c).getFloat("speed", 2f).toDouble()
    val COLOURS = listOf(false to "Colour", true to "Greyscale")
    fun grey(c: Context) = prefs(c).getBoolean("grey", false)
    fun intervalMs(rate: String) = when (rate) { "smooth" -> 100L; "second" -> 1000L; "minute" -> 60_000L; else -> Long.MAX_VALUE }
    /** Same, for the full-screen viewer: Smooth there means as close to [GlRenderer.VIEWER_FPS] as the GPU allows. */
    fun viewerIntervalMs(rate: String) = if (rate == "smooth") 1000L / GlRenderer.VIEWER_FPS else intervalMs(rate)
    /** Longest slice of dive time one frame may advance (slow rates jump further, but not blindly). */
    fun maxStep(rate: String) = when (rate) { "smooth" -> 0.25; "second" -> 1.0; "minute" -> 3.0; else -> 5.0 }
}

/** A "Full screen" button and two plain radio lists; also the data source's config screen. */
class SettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 60, 40, 80) }
        fun header(s: String) = col.addView(TextView(this).apply { text = s; textSize = 16f; setPadding(0, 24, 0, 8) })
        fun <T> group(items: List<Pair<T, String>>, current: T, save: (T) -> Unit) {
            val g = RadioGroup(this)
            items.forEachIndexed { i, (v, label) ->
                g.addView(RadioButton(this).apply { id = i + 1; text = label; isChecked = v == current })
            }
            g.setOnCheckedChangeListener { _, id -> save(items[id - 1].first); Engine.settingsChanged(applicationContext) }
            col.addView(g, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        if (Engine.FREEZER == Engine.Freezer.LISTENER && !KeepAliveListener.granted(this)) {
            col.addView(TextView(this).apply {
                text = "Background will stall after the screen sleeps. Needs a one-time grant over adb:\n${KeepAliveListener.ADB_GRANT}"
                textSize = 12f; setTextColor(0xFFFFB74D.toInt()); setPadding(0, 0, 0, 16)
            })
        }
        col.addView(Button(this).apply {
            text = "Full screen"
            setOnClickListener { startActivity(Intent(this@SettingsActivity, ViewerActivity::class.java)) }
        }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        val p = Settings.prefs(this)
        header("Set")
        group(Settings.SETS, Settings.julia(this)) { p.edit().putBoolean("julia", it).apply() }
        header("Rate")
        group(Settings.RATES, Settings.rate(this)) { p.edit().putString("rate", it).apply() }
        header("Speed")   // Mandelbrot: zoom rate; Julia: c moves 0.008/s divided by it
        group(Settings.SPEEDS, Settings.secPerOctave(this).toDouble()) { p.edit().putFloat("speed", it.toFloat()).apply() }
        header("Colours")
        group(Settings.COLOURS, Settings.grey(this)) { p.edit().putBoolean("grey", it).apply() }
        setContentView(ScrollView(this).apply { addView(col) })
    }
}
