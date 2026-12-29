package com.denseface.mandel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log

/**
 * A foreground service whose only job is to keep this process from being frozen (magic-todo ef8r).
 *
 * By 2026-12-14 the watch's Android froze the process even while KeepAliveListener was bound: proc
 * state 5 (bound foreground service) no longer carries the CPU-time capability, only a real
 * foreground service (state 4) does. Frozen, the step counter's events never reached [Moved], so the
 * face's "since moved" kept counting from 09:17 through walks at 11:07, 11:12 and 11:27 ("2h 10m and
 * I am def up walking around"). The Mandelbrot engine was frozen the same way.
 *
 * Type "health" because the step counter is what it serves (needs ACTIVITY_RECOGNITION, granted).
 * Starting it from the background needs an exemption: the app is on the battery-optimization
 * allowlist (`adb shell dumpsys deviceidle whitelist +com.denseface.mandel`, README). The
 * notification is on a silent MIN channel, and UnreadCount already leaves foreground-service
 * notifications out of the unread number. Since mandel 2.8 (magic-todo 93fr) the app doesn't declare
 * POST_NOTIFICATIONS, so the notification never reaches the tray; the service is still a real
 * foreground service (proc state 4), which is all the freezer looks at.
 */
class KeepRunningService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Keeps the face's step timer running", NotificationManager.IMPORTANCE_MIN)
                .apply { setShowBadge(false) }
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.preview)
            .setContentTitle("Dense face extras")
            .setContentText("Counting time since you last moved")
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
        try {
            startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH)
        } catch (e: Exception) {
            Log.w(TAG, "startForeground failed; the process may be frozen and miss steps", e)
            stopSelf()
        }
        return START_STICKY
    }

    companion object {
        private const val TAG = "DenseKeepRunning"
        private const val CHANNEL = "keep_running"
        private const val ID = 1

        fun start(c: Context) {
            if (!Moved.granted(c)) return  // health FGS type needs ACTIVITY_RECOGNITION
            try {
                c.startForegroundService(Intent(c, KeepRunningService::class.java))
            } catch (e: Exception) {
                // ForegroundServiceStartNotAllowedException: not on the deviceidle allowlist.
                Log.w(TAG, "can't start from here; run: adb shell dumpsys deviceidle whitelist +com.denseface.mandel", e)
            }
        }
    }
}
