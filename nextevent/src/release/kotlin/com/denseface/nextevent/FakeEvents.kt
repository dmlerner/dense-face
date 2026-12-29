package com.denseface.nextevent

import android.content.Context

/** Release build: no fake events (the debug source set has the emulator test hook). */
object FakeEvents {
    fun events(ctx: Context, now: Long): List<Event>? = null
}
