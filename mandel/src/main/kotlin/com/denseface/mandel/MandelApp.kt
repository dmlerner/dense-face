package com.denseface.mandel

import android.app.Application

/**
 * Starts the [Engine] whenever the process starts, not only when the system asks the complication
 * service for data. The system only asks after we call requestUpdateAll, so if the process is killed
 * and then restarted by something else (KeepAliveListener's binding rebinds it within seconds), the
 * old code never started the engine and the face kept showing the last frame forever (magic-todo dz76).
 * The engine reads the saved active slots and the display state itself, so it idles if there is no slot.
 */
class MandelApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Engine.ensureStarted(this)
        Moved.start(this)  // time since Alex last moved, for the face (bsta)
        KeepRunningService.start(this)  // or the freezer parks us and steps are missed (ef8r)
    }
}
