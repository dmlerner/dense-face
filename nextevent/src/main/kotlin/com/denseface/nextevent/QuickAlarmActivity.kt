package com.denseface.nextevent

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CompactButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.TimePicker
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * What the face's alarm slot opens (Next event 2.0, DENSE-qndvnv; 2.4, magic-todo kf9x):
 * always opens the one-off alarm time picker directly, with a compact button at the top to cancel
 * the next pending alarm when one is set. No link to Clock's recurring alarms. A quick alarm is
 * gone once it has rung.
 */
class QuickAlarmActivity : ComponentActivity() {
    private var pending by mutableStateOf<List<LocalDateTime>>(emptyList())
    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) finish() else Toast.makeText(this, "Without notifications the alarm can't ring", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        QuickAlarm.schedule(this) // heals a lost registration
        pending = QuickAlarm.pending(this)
        setContent { MaterialTheme { Screen() } }
    }

    override fun onResume() {
        super.onResume()
        pending = QuickAlarm.pending(this)
    }

    @Composable
    private fun Screen() {
        val needsFullScreen = !getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        // No clock on the picker: it would sit on top of the picker's own "Hour" / "Minute" label.
        AppScaffold(timeText = { if (needsFullScreen) TimeText() }) {
            if (needsFullScreen) {
                PermissionScreen()
            } else {
                val initialTime = remember { QuickAlarm.defaultPickerTime() }
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val next = pending.firstOrNull()
                    if (next != null) {
                        val extra = if (pending.size > 1) " (+${pending.size - 1})" else ""
                        CompactButton(
                            onClick = {
                                QuickAlarm.cancel(this@QuickAlarmActivity, next)
                                pending = QuickAlarm.pending(this@QuickAlarmActivity)
                                Toast.makeText(this@QuickAlarmActivity, "Cancelled ${label(next)}", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.padding(top = 6.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(),
                            label = { Text("Cancel ${label(next)}$extra") },
                        )
                    }
                    TimePicker(
                        modifier = Modifier.weight(1f),
                        initialTime = initialTime,
                        onTimePicked = { picked(it) },
                    )
                }
            }
        }
    }

    @Composable
    private fun PermissionScreen() {
        val state = rememberTransformingLazyColumnState()
        ScreenScaffold(scrollState = state) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding) {
                item { ListHeader { Text("Alarm") } }
                item {
                    FilledTonalButton(
                        onClick = {
                            startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Allow full-screen alarm") },
                    )
                }
            }
        }
    }

    private fun label(at: LocalDateTime) =
        NextAlarmService.timeLabel(QuickAlarm.epochMs(at), ZoneId.systemDefault(), DateFormat.is24HourFormat(this))

    private fun picked(time: java.time.LocalTime) {
        val at = QuickAlarm.setAt(this, time)
        pending = QuickAlarm.pending(this)
        // The ring is a notification's full-screen intent, which needs notifications allowed.
        Toast.makeText(this, "Alarm ${label(at)}, ${QuickAlarm.untilLabel(System.currentTimeMillis(), QuickAlarm.epochMs(at))}", Toast.LENGTH_LONG).show()
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) finish()
        else askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
