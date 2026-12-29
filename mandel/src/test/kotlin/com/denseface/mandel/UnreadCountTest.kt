package com.denseface.mandel

import android.app.Notification
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnreadCountTest {
    @Test fun messagesCount() {
        assertTrue(UnreadCount.counts("com.google.android.apps.messaging", 0))
        assertTrue(UnreadCount.counts("com.google.android.gm", Notification.FLAG_AUTO_CANCEL))
    }

    @Test fun noiseDoseAndIntervalTimerDont() {
        for (p in listOf("com.noisedose", "com.noisedose.app", "com.wearinterval", "com.intervaltimer"))
            assertFalse(p, UnreadCount.counts(p, 0))
    }

    @Test fun statusNotificationsDont() {
        assertFalse(UnreadCount.counts("com.example", Notification.FLAG_FOREGROUND_SERVICE))
        assertFalse(UnreadCount.counts("com.example", Notification.FLAG_ONGOING_EVENT))
        assertFalse(UnreadCount.counts("com.example", Notification.FLAG_GROUP_SUMMARY))
    }
}

class UnreadCountProcessTest {
    @Test fun runningThingsDont() {
        for (c in listOf(Notification.CATEGORY_PROGRESS, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_WORKOUT,
                Notification.CATEGORY_STOPWATCH, Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_SERVICE))
            assertFalse(c, UnreadCount.counts("com.example", 0, c))
        assertFalse(UnreadCount.counts("com.example", 0, null, process = true))
        assertFalse(UnreadCount.counts("com.example", Notification.FLAG_NO_CLEAR))
    }

    @Test fun hiddenChannelsDont() { // 2myt: a MIN or blocked channel isn't in the tray to be cleared
        assertFalse(UnreadCount.counts("com.example", 0, importance = android.app.NotificationManager.IMPORTANCE_MIN))
        assertFalse(UnreadCount.counts("com.example", 0, importance = android.app.NotificationManager.IMPORTANCE_NONE))
        assertTrue(UnreadCount.counts("com.example", 0, importance = android.app.NotificationManager.IMPORTANCE_LOW))
    }

    @Test fun messagesWithCategoryCount() {
        for (c in listOf(Notification.CATEGORY_MESSAGE, Notification.CATEGORY_EMAIL, Notification.CATEGORY_EVENT,
                Notification.CATEGORY_REMINDER, Notification.CATEGORY_MISSED_CALL, Notification.CATEGORY_SOCIAL, null))
            assertTrue("$c", UnreadCount.counts("com.example", Notification.FLAG_AUTO_CANCEL, c))
    }
}
