# Alex's previous watch face (read off the watch 2026-11-13)

`dumpsys wallpaper` + `dumpsys activity service com.google.android.wearable.watchface.rwf/com.google.android.wearable.watchface.analogarc.AnalogArcWatchFaceService`
on the Pixel Watch 5 (Wear OS on Android 17, API 37, 426x426).

Face: Pixel **Analog Arc** (`com.google.android.wearable.watchface.rwf`), style
`COLORWAYS -> Cloud`, `COMPLICATIONS_LAYOUT_STYLES -> Max 4`, `TICK_STYLES -> Simple Indices`, seconds hidden.

| slot | position (fraction of screen) | data source | type shown |
|---|---|---|---|
| 0 | left bulb (0.19,0.39)-(0.41,0.61) | `com.google.android.deskclock/.complications.StopwatchProviderService` | SHORT_TEXT |
| 1 | top bulb | `com.google.android.deskclock/.complications.NextAlarmProviderService` | SHORT_TEXT |
| 2 | right bulb | `com.google.android.wearable.sysui/...complications.providers.DayAndDateProviderService` | SHORT_TEXT |
| 3 | bottom bulb | `com.google.android.calendar/com.google.android.apps.calendar.wear.complication.NextEventComplicationService` | SHORT_TEXT (a tiny circle) |
| 5 | top-left quadrant arc | `com.noisedose/com.noisedose.wear.surface.NoiseSegmentedComplicationService` | WEIGHTED_ELEMENTS |
| 6 | top-right quadrant arc | `com.fitbit.FitbitMobile/com.fitbit.complications.offloadable.steps.OffloadableStepsComplicationDataSourceService` | RANGED_VALUE (0..10000) |
| 7 | bottom-left quadrant arc | `com.batteryleft/com.batteryleft.wear.PercentFirstComplication` | RANGED_VALUE (0..100) |
| 8 | bottom-right quadrant arc | `com.google.android.apps.weather/com.google.android.wearable.weather.pixel.ui.complications.currentweather.CWComplicationService` | RANGED_VALUE |

Slots 4 (linear, bottom), 9 (top half arc) and 10 (bottom half arc) existed but were disabled.

To go back: long-press the face on the watch and pick Analog Arc (it keeps its own settings), or
`adb shell am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE --es operation set-watchface --es watchFaceId com.google.android.wearable.watchface.rwf`
(may need the full component; long-press is simplest).
