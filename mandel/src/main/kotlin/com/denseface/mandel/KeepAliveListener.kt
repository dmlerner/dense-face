package com.denseface.mandel

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Being a bound listener keeps the process out of the cached/frozen state. Since 2.0 it also
 * counts the notifications for the face's unread readout ([UnreadCount]).
 */
class KeepAliveListener : NotificationListenerService() {
    override fun onListenerConnected() { KeepRunningService.start(this); recount() }
    override fun onListenerDisconnected() {
        UnreadCount.set(applicationContext, null)
        // Ask to be bound again, so the filtered count (and the keep-alive) come back by themselves (zhtc).
        requestRebind(ComponentName(applicationContext, KeepAliveListener::class.java))
    }
    override fun onNotificationPosted(sbn: StatusBarNotification?) = recount()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = recount()

    override fun onNotificationRankingUpdate(rankingMap: RankingMap?) = recount() // a channel's importance changed

    private fun recount() {
        val n = try {
            val ranking = currentRanking
            val r = Ranking()
            val news = activeNotifications?.filter { sbn ->
                if (ranking != null && ranking.getRanking(sbn.key, r))
                    !r.isSuspended && UnreadCount.counts(sbn, r.importance)
                else UnreadCount.counts(sbn)
            }
            UnreadCount.counted = news?.map { describe(it) } ?: emptyList()
            news?.size
        } catch (e: Exception) {  // SecurityException while (re)binding
            Log.w("mandel", "unread recount failed", e)
            null
        }
        UnreadCount.set(applicationContext, n)
    }

    private fun describe(sbn: StatusBarNotification): String {
        val n = sbn.notification
        val title = n.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.take(40)
        return "${sbn.packageName} ch=${n.channelId} cat=${n.category} flags=0x${Integer.toHexString(n.flags)} " +
            "posted=${java.time.Instant.ofEpochMilli(sbn.postTime)} title=$title"
    }

    // `adb shell dumpsys activity service com.denseface.mandel/.KeepAliveListener` shows what the
    // face's unread number is made of (magic-todo 2myt).
    override fun dump(fd: java.io.FileDescriptor?, w: java.io.PrintWriter, args: Array<out String>?) {
        w.println("unread=${UnreadCount.value}")
        UnreadCount.counted.forEach { w.println("  $it") }
    }

    companion object {
        /** The one-time grant. Wear has no settings screen for it, so it is adb only. */
        const val ADB_GRANT = "adb shell cmd notification allow_listener com.denseface.mandel/.KeepAliveListener"

        /** False on a fresh install until [ADB_GRANT] runs; then the background freezes after the first screen-off. */
        fun granted(c: Context): Boolean =
            c.getSystemService(NotificationManager::class.java)
                .isNotificationListenerAccessGranted(ComponentName(c, KeepAliveListener::class.java))
    }
}
