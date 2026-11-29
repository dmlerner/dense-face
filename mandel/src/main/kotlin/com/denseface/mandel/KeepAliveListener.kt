package com.denseface.mandel

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService

/** Does nothing. Being a bound listener keeps the process out of the cached/frozen state. */
class KeepAliveListener : NotificationListenerService() {
    companion object {
        /** The one-time grant. Wear has no settings screen for it, so it is adb only. */
        const val ADB_GRANT = "adb shell cmd notification allow_listener com.denseface.mandel/.KeepAliveListener"

        /** False on a fresh install until [ADB_GRANT] runs; then the background freezes after the first screen-off. */
        fun granted(c: Context): Boolean =
            c.getSystemService(NotificationManager::class.java)
                .isNotificationListenerAccessGranted(ComponentName(c, KeepAliveListener::class.java))
    }
}
