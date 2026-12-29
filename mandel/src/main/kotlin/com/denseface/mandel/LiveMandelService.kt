package com.denseface.mandel

import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.CountUpTimeReference
import androidx.wear.watchface.complications.data.TimeDifferenceComplicationText
import androidx.wear.watchface.complications.data.TimeDifferenceStyle
import java.time.Instant
import java.util.concurrent.TimeUnit
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService

/**
 * Thin shell: the [Engine] renders; this only hands out the latest frame. As LONG_TEXT (the
 * Dense face since 5.6) the frame is the small image and the text is [UnreadCount] ("0" when
 * none), or "--" when there is no count, which the face reads like locked-watch data and
 * shows the system's own count instead. The title (since 2.2, magic-todo bsta) is the time since
 * Alex last moved ([Moved]), a count-up the face renders live ("23m", "2h 10m"), or "--" before the
 * first movement is seen; since 2.4 (magic-todo ec14), while walking, this walk's steps and its
 * length so far ("+3240^1", see sinceMoved).
 */
class LiveMandelService : SuspendingComplicationDataSourceService() {
    override fun onComplicationActivated(complicationInstanceId: Int, type: ComplicationType) {
        Engine.activate(applicationContext, complicationInstanceId)
    }

    override fun onComplicationDeactivated(complicationInstanceId: Int) {
        Engine.deactivate(applicationContext, complicationInstanceId)
    }

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        Engine.ensureStarted(applicationContext)
        // Off (93fr): a black image, so the face keeps the unread count and since-moved title.
        if (Engine.off()) return build(request.complicationType, BLACK, UnreadCount.value)
        val bmp = Engine.fetch()
            ?: return getPreviewData(request.complicationType)
        return build(request.complicationType, Icon.createWithBitmap(bmp), UnreadCount.value)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        build(type, Icon.createWithResource(this, R.drawable.preview), UnreadCount.value)

    private companion object {
        val BLACK: Icon by lazy {
            Icon.createWithBitmap(android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
                .apply { eraseColor(android.graphics.Color.BLACK) })
        }
    }

    private fun build(type: ComplicationType, icon: Icon, unread: Int?): ComplicationData? {
        val image = SmallImage.Builder(icon, SmallImageType.PHOTO).build()
        val desc = PlainComplicationText.Builder("Mandelbrot").build()
        return when (type) {
            ComplicationType.LONG_TEXT ->
                LongTextComplicationData.Builder(PlainComplicationText.Builder(unread?.toString() ?: "--").build(), desc)
                    .setSmallImage(image)
                    .setTitle(sinceMoved())
                    .build()
            ComplicationType.SMALL_IMAGE -> SmallImageComplicationData.Builder(image, desc).build()
            else -> null
        }
    }

    // While walking (magic-todo ec14): "+" + the length of the steps text + the steps + the walk's
    // length so far, e.g. "+51,24012m"; the face splits it into "+1,240" over "12m" (WFF drops a
    // newline in a text). Otherwise the time since the last movement.
    private fun sinceMoved() = Moved.walking()?.let { (start, steps) ->
        val n = "%,d".format(steps)
        countUp(start).setText("+${n.length}$n^1").build()
    } ?: Moved.frozenText()?.let { PlainComplicationText.Builder(it).build() }
        ?: Moved.lastMovedMs?.let { countUp(it).build() } ?: PlainComplicationText.Builder("--").build()

    private fun countUp(ms: Long) =
        TimeDifferenceComplicationText.Builder(TimeDifferenceStyle.SHORT_DUAL_UNIT, CountUpTimeReference(Instant.ofEpochMilli(ms)))
            .setMinimumTimeUnit(TimeUnit.MINUTES)
}
