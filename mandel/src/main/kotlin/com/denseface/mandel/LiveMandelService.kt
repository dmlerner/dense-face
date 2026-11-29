package com.denseface.mandel

import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService

/** Thin shell: the [Engine] renders; this only hands out the latest frame. */
class LiveMandelService : SuspendingComplicationDataSourceService() {
    override fun onComplicationActivated(complicationInstanceId: Int, type: ComplicationType) {
        Engine.activate(applicationContext, complicationInstanceId)
    }

    override fun onComplicationDeactivated(complicationInstanceId: Int) {
        Engine.deactivate(applicationContext, complicationInstanceId)
    }

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        Engine.ensureStarted(applicationContext)
        val bmp = Engine.fetch()
            ?: return getPreviewData(request.complicationType)
        return build(Icon.createWithBitmap(bmp))
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        if (type == ComplicationType.SMALL_IMAGE) build(Icon.createWithResource(this, R.drawable.preview)) else null

    private fun build(icon: Icon) = SmallImageComplicationData.Builder(
        SmallImage.Builder(icon, SmallImageType.PHOTO).build(),
        PlainComplicationText.Builder("Mandelbrot").build(),
    ).build()
}
