package com.denseface.nextevent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * Debug-only test hook for the quick alarms on the emulator (DENSE-qndvnv, magic-todo vcgr): adds one
 * that rings in N seconds, alongside any already pending.
 *   adb shell am broadcast -n com.denseface.nextevent/.SetQuickAlarm --ei in_s 30
 * in_s < 0 cancels them all.
 */
class SetQuickAlarm : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val s = intent.getIntExtra("in_s", 60)
        if (s < 0) QuickAlarm.cancelAll(ctx)
        else QuickAlarm.set(ctx, LocalDateTime.now().plusSeconds(s.toLong()).truncatedTo(ChronoUnit.SECONDS), 0)
    }
}
