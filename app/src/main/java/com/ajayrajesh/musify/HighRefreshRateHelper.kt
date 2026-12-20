package com.ajayrajesh.musify

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.view.Display

/**
 * Clean-room High Refresh Rate Display Negotiator (inspired by Levyra's `HighRefreshRate.kt`).
 *
 * Requests the display's highest refresh rate (90Hz / 120Hz) at native resolution so Compose
 * animations and Obsidian Glass visuals stay silk-smooth, while automatically releasing back
 * to system default (`modeId = 0`) whenever Android Power Save Mode is active.
 */
object HighRefreshRateHelper {

    fun applyPreferredRefreshRate(activity: Activity) {
        runCatching {
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                activity.display
            } else {
                @Suppress("DEPRECATION")
                activity.windowManager.defaultDisplay
            } ?: return

            val powerSave = (activity.getSystemService(Context.POWER_SERVICE) as? PowerManager)
                ?.isPowerSaveMode == true
            val targetModeId = if (powerSave) 0 else selectHighestModeId(display) ?: return

            val attrs = activity.window.attributes
            if (attrs.preferredDisplayModeId != targetModeId) {
                attrs.preferredDisplayModeId = targetModeId
                activity.window.attributes = attrs
            }
        }
    }

    private fun selectHighestModeId(display: Display): Int? {
        val current = display.mode ?: return null
        val best = display.supportedModes
            .filter {
                it.physicalWidth == current.physicalWidth &&
                    it.physicalHeight == current.physicalHeight
            }
            .maxByOrNull { it.refreshRate }
            ?: return null
        return best.modeId
    }
}
