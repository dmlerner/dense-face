package com.denseface.sampledata

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester

object Variant {
    private const val PREFS = "variant"
    fun get(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("v", 0)
    fun set(ctx: Context, v: Int) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("v", v).commit()
}

/** `adb shell am broadcast -a com.denseface.sampledata.SET_VARIANT -n com.denseface.sampledata/.SetVariantReceiver --ei v 1` */
class SetVariantReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Variant.set(context, intent.getIntExtra("v", 0))
        listOf(
            AlarmService::class, StopwatchService::class, DayDateService::class, CalendarService::class,
            NoiseService::class, StepsService::class, BatteryService::class, WeatherService::class,
            TimerService::class, BackgroundService::class,
        ).forEach {
            ComplicationDataSourceUpdateRequester
                .create(context, ComponentName(context, it.java))
                .requestUpdateAll()
        }
    }
}
