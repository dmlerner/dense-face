package com.denseface.nextevent

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.provider.CalendarContract
import android.util.Log

/**
 * Watches the watch's calendar providers for any content change (edits, additions, deletions, syncs)
 * and immediately requests a complication update. Without this, Wear OS throttles UPDATE_PERIOD_SECONDS
 * well past 5 minutes so edited event times stay stale on the watch face even after the calendar app
 * has the new time (magic-todo 9j3b).
 */
class CalendarWatchJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        Log.i(TAG, "calendar changed: uris=${params.triggeredContentUris?.joinToString()}")
        NextEventService.requestUpdate(this)
        // TriggerContentUri jobs are one-shot once fired; re-arm immediately for future edits.
        schedule(this)
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean {
        schedule(this)
        return false
    }

    companion object {
        private const val TAG = "NextEvent"
        private const val JOB_ID = 9301
        private val WEARABLE_CALENDAR_URI = Uri.parse("content://com.google.android.wearable.provider.calendar")

        fun ensureScheduled(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(JOB_ID) == null) schedule(ctx)
        }

        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            val flags = JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS
            val job = JobInfo.Builder(JOB_ID, ComponentName(ctx, CalendarWatchJob::class.java))
                .addTriggerContentUri(JobInfo.TriggerContentUri(WEARABLE_CALENDAR_URI, flags))
                .addTriggerContentUri(JobInfo.TriggerContentUri(CalendarContract.CONTENT_URI, flags))
                .setTriggerContentUpdateDelay(1_000L)
                .setTriggerContentMaxDelay(3_000L)
                .build()
            val res = js.schedule(job)
            if (res != JobScheduler.RESULT_SUCCESS) {
                Log.w(TAG, "CalendarWatchJob schedule failed: $res")
            }
        }
    }
}
