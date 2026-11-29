package com.denseface.mandel

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager

/**
 * The live dive full screen, at the display's own resolution. [Engine] does the drawing (same
 * thread, same Autopilot, same Rate and Zoom speed), so the dive carries on from the face background
 * and back. Keeps the screen on; draws only while resumed with a surface and the display ON.
 */
class ViewerActivity : Activity(), SurfaceHolder.Callback {
    private var resumed = false
    private var holder: SurfaceHolder? = null
    private var w = 0
    private var h = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showOverLockFor(intent)
        setContentView(SurfaceView(this).also { sv ->
            sv.holder.addCallback(this)
            // Test hook: `--ei fixed_size 480` gives the old 426 px watch the new 480 px watch's GPU load
            // (the compositor scales the surface to the screen).
            intent.getIntExtra(EXTRA_FIXED_SIZE, 0).takeIf { it > 0 }?.let { sv.holder.setFixedSize(it, it) }
        })
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); showOverLockFor(intent) }

    /**
     * Test hook: the watch is only on adb while charging, i.e. off-wrist and locked, and Wear hides
     * an ordinary activity behind the lock screen at once. `am start ... --ez show_when_locked true`
     * lets an unattended check see the viewer anyway. Nothing private is on screen.
     */
    private fun showOverLockFor(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_SHOW_WHEN_LOCKED, false) == true) setShowWhenLocked(true)
    }

    companion object {
        const val EXTRA_SHOW_WHEN_LOCKED = "show_when_locked"
        const val EXTRA_FIXED_SIZE = "fixed_size"
    }

    override fun onResume() { super.onResume(); resumed = true; attach() }

    override fun onPause() { resumed = false; Engine.detachViewer(); super.onPause() }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        this.holder = holder; w = width; h = height
        attach()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) { this.holder = null; Engine.detachViewer() }

    private fun attach() {
        val hd = holder ?: return
        if (resumed && w > 0 && h > 0) Engine.attachViewer(this, hd.surface, w, h)
    }
}
