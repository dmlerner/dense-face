package com.denseface.nextevent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import java.time.ZoneId

/**
 * Full-screen ring for the quick alarm (RingService's full-screen intent): the time, Snooze, Dismiss.
 * Shows over the lock screen and turns the screen on. Back or leaving it does not stop the alarm;
 * only the buttons (here or on the notification) or the auto-snooze do. Closes when ringing stops.
 */
class RingActivity : ComponentActivity() {
    private val done = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        registerReceiver(done, IntentFilter(RingService.ACTION_DONE), RECEIVER_NOT_EXPORTED)
        val now = NextAlarmService.timeLabel(System.currentTimeMillis(), ZoneId.systemDefault(), DateFormat.is24HourFormat(this))
        setContent {
            MaterialTheme {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(now, style = MaterialTheme.typography.displayMedium)
                    Button(
                        onClick = { act(RingService.ACTION_SNOOZE) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Snooze ${QuickAlarm.SNOOZE.toMinutes()}m") },
                    )
                    FilledTonalButton(
                        onClick = { act(RingService.ACTION_DISMISS) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Dismiss") },
                    )
                }
            }
        }
        if (!RingService.ringing) finish() // opened from a stale notification
    }

    private fun act(action: String) {
        RingService.send(this, action)
        finish()
    }

    override fun onDestroy() {
        unregisterReceiver(done)
        super.onDestroy()
    }
}
