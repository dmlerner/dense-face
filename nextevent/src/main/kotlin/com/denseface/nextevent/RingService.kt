package com.denseface.nextevent

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.provider.Settings
import android.text.format.DateFormat
import android.util.Log
import android.view.View
import android.view.WindowManager
import java.time.ZoneId

/**
 * The quick alarm ringing: a foreground service that vibrates (no sound, ever) until it is dismissed or snoozed, and shows [RingActivity] full screen through its
 * notification's full-screen intent (a heads-up with Snooze / Dismiss if the watch is in use).
 * After [QuickAlarm.RING_FOR] unanswered it snoozes by itself, [QuickAlarm.MAX_AUTO_SNOOZES] times.
 *
 * Type systemExempted: the type for alarm apps (it needs USE_EXACT_ALARM, which the app holds), and
 * it may start from the alarm and from BOOT_COMPLETED.
 */
class RingService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var wake: PowerManager.WakeLock? = null
    private var overlay: View? = null
    private val timeout = Runnable {
        Log.i(QuickAlarm.TAG, "unanswered for ${QuickAlarm.RING_FOR}")
        if (QuickAlarm.mayAutoSnooze(this)) QuickAlarm.snooze(this, auto = true) else QuickAlarm.clearRinging(this)
        finishRinging()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SNOOZE -> { QuickAlarm.snooze(this); finishRinging() }
            ACTION_DISMISS -> { QuickAlarm.clearRinging(this); finishRinging() }
            else -> ring()
        }
        return START_NOT_STICKY
    }

    private fun ring() {
        if (ringing) {
            // A second trigger: the same alarm again (RingActivity and the backup broadcast both start
            // us), or another pending alarm came due while this one rings. That one joins this ring,
            // which runs its full RING_FOR again; the next pending alarm is registered.
            startForeground(QuickAlarm.NOTIFY_RING, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            QuickAlarm.startRinging(this)
            handler.removeCallbacks(timeout)
            handler.postDelayed(timeout, QuickAlarm.RING_FOR.toMillis())
            return
        }
        ringing = true // before the notification: its full-screen RingActivity checks this
        QuickAlarm.channel(this)
        startForeground(QuickAlarm.NOTIFY_RING, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        QuickAlarm.startRinging(this) // takes the due alarm(s) off the list, registers the next one
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dense:quickalarm")
            .apply { acquire(QuickAlarm.RING_FOR.toMillis() + 60_000) }
        // Alarm usage: vibrates through Do Not Disturb and bedtime mode like Clock's alarms.
        getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(
            VibrationEffect.createWaveform(PATTERN, 0),
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM),
        )
        openRingScreen()
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, QuickAlarm.RING_FOR.toMillis())
        Log.i(QuickAlarm.TAG, "ringing")
    }

    /**
     * Wear's system UI ignores a non-system app's full-screen intent, and Android 15+ blocks a
     * background service (and AlarmManager's activity intents) from opening an activity (emulator,
     * Wear OS 6, 2026-12-04). One way remains for a sideloaded app: with "display over other apps"
     * (SYSTEM_ALERT_WINDOW, granted once over adb, README) and a visible overlay window, a start
     * is allowed. So: a 1-px overlay, then the ring screen, then the overlay goes. Without the
     * permission the alarm still vibrates and the notification's Snooze / Dismiss work.
     */
    private fun openRingScreen() {
        if (!Settings.canDrawOverlays(this)) {
            Log.w(QuickAlarm.TAG, "no 'display over other apps': ring screen can't open, vibration only")
            return
        }
        val wm = getSystemService(WindowManager::class.java)
        val v = View(this)
        runCatching {
            wm.addView(v, WindowManager.LayoutParams(
                1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT,
            ))
            overlay = v
        }.onFailure { Log.w(QuickAlarm.TAG, "overlay failed", it) }
        // Once the overlay is laid out (visible), open the screen; drop the overlay a little later.
        handler.postDelayed({
            runCatching { startActivity(ringIntent()) }.onFailure { Log.w(QuickAlarm.TAG, "ring screen not opened", it) }
        }, 300)
        handler.postDelayed({ removeOverlay() }, 3_000)
    }

    private fun removeOverlay() {
        overlay?.let { v -> runCatching { getSystemService(WindowManager::class.java).removeView(v) } }
        overlay = null
    }

    private fun finishRinging() {
        removeOverlay()
        handler.removeCallbacks(timeout)
        getSystemService(VibratorManager::class.java).defaultVibrator.cancel()
        wake?.takeIf { it.isHeld }?.release()
        ringing = false
        sendBroadcast(Intent(ACTION_DONE).setPackage(packageName))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        Log.i(QuickAlarm.TAG, "stopped ringing")
    }

    override fun onDestroy() {
        removeOverlay()
        handler.removeCallbacksAndMessages(null)
        if (ringing) getSystemService(VibratorManager::class.java).defaultVibrator.cancel()
        wake?.takeIf { it.isHeld }?.release()
        ringing = false
        super.onDestroy()
    }

    private fun ringIntent() = Intent(this, RingActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)

    private fun notification(): Notification {
        val label = NextAlarmService.timeLabel(System.currentTimeMillis(), ZoneId.systemDefault(), DateFormat.is24HourFormat(this))
        val full = PendingIntent.getActivity(this, 20, ringIntent(), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun action(title: String, act: String, code: Int) = Notification.Action.Builder(
            null, title, PendingIntent.getService(this, code, Intent(this, RingService::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE),
        ).build()
        return Notification.Builder(this, QuickAlarm.CHANNEL)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle("Alarm $label")
            .setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .addAction(action("Snooze ${QuickAlarm.SNOOZE.toMinutes()}m", ACTION_SNOOZE, 21))
            .addAction(action("Dismiss", ACTION_DISMISS, 22))
            .build()
    }

    companion object {
        const val ACTION_SNOOZE = "com.denseface.nextevent.SNOOZE"
        const val ACTION_DISMISS = "com.denseface.nextevent.DISMISS"
        /** Sent (to this package only) when ringing stops, so an open RingActivity closes. */
        const val ACTION_DONE = "com.denseface.nextevent.RING_DONE"
        /** 0.8 s on, 0.6 s off, repeating. */
        private val PATTERN = longArrayOf(0, 800, 600)
        @Volatile var ringing = false
            private set

        fun start(ctx: Context) {
            try {
                ctx.startForegroundService(Intent(ctx, RingService::class.java))
            } catch (e: Exception) {
                // Should not happen (alarms and boot may start it); leave a trace rather than crash the receiver.
                Log.e(QuickAlarm.TAG, "couldn't start RingService", e)
            }
        }

        fun send(ctx: Context, action: String) = ctx.startService(Intent(ctx, RingService::class.java).setAction(action))
    }
}
