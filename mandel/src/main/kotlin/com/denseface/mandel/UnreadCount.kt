package com.denseface.mandel

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.service.notification.StatusBarNotification
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester

/**
 * The face's unread count: news only, never something that is just running (magic-todo 4mbh,
 * Alex: "exclude noise dose and [the] interval timer"; zhtc: "exclude process[es], I hate that
 * these are conflated"). Wear's own UNREAD_NOTIFICATION_COUNT counts every notification, and a
 * watch face can't filter it, so [KeepAliveListener] counts here and [LiveMandelService] hands the
 * number to the face as its LONG_TEXT text.
 */
object UnreadCount {
    /** NoiseDose (both flavors), the interval timer (wearinterval2, and the retired rewrite). */
    val EXCLUDED_PACKAGES = setOf("com.noisedose", "com.noisedose.app", "com.wearinterval", "com.intervaltimer")

    /** Status, not news: foreground-service, ongoing and can't-clear notifications, and group summaries (their children count). */
    private const val NOT_NEWS = Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_ONGOING_EVENT or
        Notification.FLAG_NO_CLEAR or Notification.FLAG_GROUP_SUMMARY

    /** Categories that describe something running rather than something to read (zhtc). */
    val PROCESS_CATEGORIES = setOf(
        Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SERVICE, Notification.CATEGORY_TRANSPORT,
        Notification.CATEGORY_STOPWATCH, Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_WORKOUT,
        Notification.CATEGORY_CALL, Notification.CATEGORY_ALARM, Notification.CATEGORY_STATUS,
        Notification.CATEGORY_SYSTEM, Notification.CATEGORY_LOCATION_SHARING,
    )

    /**
     * Whether a notification is news. [process] is true for one that shows a running thing even when
     * its app didn't flag it ongoing: a progress bar, or media controls (a paused player).
     */
    fun counts(pkg: String, flags: Int, category: String? = null, process: Boolean = false,
               importance: Int = NotificationManager.IMPORTANCE_DEFAULT): Boolean =
        pkg !in EXCLUDED_PACKAGES && flags and NOT_NEWS == 0 && category !in PROCESS_CATEGORIES && !process &&
            importance > NotificationManager.IMPORTANCE_MIN

    /**
     * [importance] is the channel's, from the listener's ranking. MIN (and NONE, a blocked channel)
     * notifications are folded away or not shown in the tray, so a "1" for one of them could never be
     * cleared by looking (magic-todo 2myt, Alex: "showing one notification permanently").
     */
    fun counts(sbn: StatusBarNotification, importance: Int = NotificationManager.IMPORTANCE_DEFAULT): Boolean {
        val n = sbn.notification
        val x = n.extras
        val process = x != null && (x.getInt(Notification.EXTRA_PROGRESS_MAX) > 0 ||
            x.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE) ||
            x.getString(Notification.EXTRA_TEMPLATE)?.contains("MediaStyle") == true ||
            x.containsKey(Notification.EXTRA_MEDIA_SESSION))
        return counts(sbn.packageName, n.flags, n.category, process, importance)
    }

    /** What the last recount counted, one line each, for `dumpsys activity service com.denseface.mandel/.KeepAliveListener`. */
    @Volatile var counted: List<String> = emptyList()

    /** Null until the listener is connected (not granted, or rebinding): the face then hides the count. */
    @Volatile var value: Int? = null
        private set

    fun set(ctx: Context, n: Int?) {
        if (n == value) return
        value = n
        ComplicationDataSourceUpdateRequester.create(ctx, ComponentName(ctx, LiveMandelService::class.java)).requestUpdateAll()
    }
}
