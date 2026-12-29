package com.denseface.nextevent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Debug-only test hook for the emulator (it has no Wear calendar provider). Events are stored as
 * offsets from the moment they were set, so a state keeps moving in real time:
 *   adb shell am broadcast -n com.denseface.nextevent/.SetFakeEvents --es spec 'Dentist,130,190,0;Standup,-10,50,0'
 * spec = title,beginOffsetMin,endOffsetMin,allDay[;...]; an empty spec clears them.
 */
object FakeEvents {
    const val PREFS = "fake_events"

    fun events(ctx: Context, now: Long): List<Event>? {
        val p = ctx.getSharedPreferences("fake_events", Context.MODE_PRIVATE)
        val spec = p.getString("spec", null)?.takeIf { it.isNotBlank() } ?: return null
        val base = p.getLong("base", now)
        return spec.split(';').filter { it.isNotBlank() }.map {
            val f = it.split(',')
            Event(f[0], base + (f[1].toDouble() * 60_000).toLong(), base + (f[2].toDouble() * 60_000).toLong(), f.getOrNull(3) == "1")
        }
    }
}

class SetFakeEvents : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        ctx.getSharedPreferences("fake_events", Context.MODE_PRIVATE).edit()
            .putString("spec", intent.getStringExtra("spec") ?: "")
            .putLong("base", System.currentTimeMillis()).apply()
        NextEventService.requestUpdate(ctx)
    }
}
