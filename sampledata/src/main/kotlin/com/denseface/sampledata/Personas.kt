package com.denseface.sampledata

import android.content.Context
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.GoalProgressComplicationData
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.data.WeightedElementsComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService

/** What one persona shows in one variant. */
data class Content(
    val text: String,
    val title: String? = null,
    val value: Float = 50f,
    val min: Float = 0f,
    val max: Float = 100f,
    /** Weights for WEIGHTED_ELEMENTS (green, yellow, orange, red). */
    val weights: List<Float> = listOf(40f, 25f, 10f, 5f),
)

/** variant 0 = typical, 1 = stress (longest strings, edge values); variant 2 is derived (text only). */
class Persona(val icon: Int, val typical: Content, val stress: Content)

abstract class PersonaService(private val persona: Persona) : SuspendingComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        build(this, persona, 0, type)

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData =
        build(this, persona, Variant.get(this), request.complicationType)

    companion object {
        private val COLORS = listOf(0xFF4CAF50.toInt(), 0xFFFFEB3B.toInt(), 0xFFFF9800.toInt(), 0xFFF44336.toInt())

        fun build(ctx: Context, p: Persona, variant: Int, type: ComplicationType): ComplicationData {
            val c = if (variant == 1) p.stress else p.typical
            val minimal = variant == 2
            val title = if (minimal) null else c.title
            val desc = PlainComplicationText.Builder(listOfNotNull(c.text, c.title).joinToString(" ")).build()
            fun text() = PlainComplicationText.Builder(c.text).build()
            fun titleText() = title?.let { PlainComplicationText.Builder(it).build() }
            fun mono() = MonochromaticImage.Builder(Icon.createWithResource(ctx, p.icon)).build()
            val icon = if (minimal) null else mono()
            return when (type) {
                ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(text(), desc)
                    .setTitle(titleText()).setMonochromaticImage(icon).build()

                ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(text(), desc)
                    .setTitle(titleText()).setMonochromaticImage(icon).build()

                ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(
                    c.value.coerceIn(c.min, c.max), c.min, c.max, desc,
                ).setText(text()).setTitle(titleText()).setMonochromaticImage(icon).build()

                // Goal progress allows value > target (the stress variant uses that).
                ComplicationType.GOAL_PROGRESS -> GoalProgressComplicationData.Builder(c.value, c.max, desc)
                    .setText(text()).setTitle(titleText()).setMonochromaticImage(icon).build()

                ComplicationType.WEIGHTED_ELEMENTS -> WeightedElementsComplicationData.Builder(
                    c.weights.mapIndexed { i, w ->
                        WeightedElementsComplicationData.Element(w, COLORS[i % COLORS.size])
                    },
                    desc,
                ).setText(text()).setTitle(titleText()).setMonochromaticImage(icon)
                    .setElementBackgroundColor(0xFF000000.toInt()).build()

                ComplicationType.MONOCHROMATIC_IMAGE ->
                    MonochromaticImageComplicationData.Builder(mono(), desc).build()

                ComplicationType.SMALL_IMAGE -> SmallImageComplicationData.Builder(
                    SmallImage.Builder(Icon.createWithResource(ctx, R.drawable.img_photo), SmallImageType.PHOTO).build(),
                    desc,
                ).build()

                else -> NoDataComplicationData()
            }
        }
    }
}

object Personas {
    // Dense's Next alarm (5.1): RANGED_VALUE, value = minutes until it rings, max 525602 (ALARM_MAX). Typical 8h20m
    // away (amber-green), stress the widest time 10 minutes away (red).
    val alarm = Persona(R.drawable.ic_alarm, Content("6:15AM", null, 500f, 0f, 525602f), Content("12:59PM", null, 10f, 0f, 525602f))
    val stopwatch = Persona(R.drawable.ic_stopwatch, Content("Start", null, 0f), Content("59:59", "paused", 100f))  // the Tap stopwatch's widest (TimeDifferenceStyle.STOPWATCH)
    val dayDate = Persona(R.drawable.ic_calendar, Content("Nov 14", "Sat", 14f, 1f, 30f), Content("Wed 30", "Sept", 30f, 1f, 30f))
    val calendar = Persona(
        R.drawable.ic_event,
        Content("Box dropoff", "10:00 – 11:00 AM"),
        Content("Quarterly planning sync with the infrastructure team", "10:00 – 11:30 AM · Conf room B"),
    )
    val noise = Persona(R.drawable.ic_event, Content("40", "dB", 40f), Content("120", "dB", 100f, weights = listOf(1f, 2f, 30f, 60f)))
    val steps = Persona(R.drawable.ic_footprints, Content("6,000", null, 6000f, 0f, 10000f), Content("15,000", null, 15000f, 0f, 10000f))  // 0.6 and 1.5 laps of the 10K goal
    val battery = Persona(R.drawable.ic_battery, Content("62%", "9h", 62f), Content("100%", "99h", 100f))
    val weather = Persona(R.drawable.ic_sun, Content("59°", "Sunny", 59f, 53f, 66f), Content("-104°", "Thunderstorms", -104f, -110f, 120f))
    val timer = Persona(R.drawable.ic_timer, Content("0:16", "W3", 80f), Content("12:30", "W12", 100f))  // the Interval Timer running: time left, interval
}

class AlarmService : PersonaService(Personas.alarm)
class StopwatchService : PersonaService(Personas.stopwatch)
class DayDateService : PersonaService(Personas.dayDate)
class CalendarService : PersonaService(Personas.calendar)
class NoiseService : PersonaService(Personas.noise)
class StepsService : PersonaService(Personas.steps)
class BatteryService : PersonaService(Personas.battery)
class WeatherService : PersonaService(Personas.weather)
class TimerService : PersonaService(Personas.timer)
