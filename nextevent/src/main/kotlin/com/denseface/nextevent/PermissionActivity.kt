package com.denseface.nextevent

import android.Manifest
import android.app.Activity
import android.os.Bundle

/** Asks for calendar access, refreshes the complication, and closes. */
class PermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        NextEventService.requestUpdate(this)
        finish()
    }
}
