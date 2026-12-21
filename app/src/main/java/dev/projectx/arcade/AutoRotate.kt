package dev.projectx.arcade

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager

/** Turns BitCaster with the device even when Android's own auto-rotate is off. Off follows Android. */
internal object AutoRotate {
    private fun prefs(context: Context) = context.getSharedPreferences("rotation", Context.MODE_PRIVATE)

    fun available(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_ACCELEROMETER)
    fun enabled(context: Context) = prefs(context).getBoolean("auto", false)
    fun enable(context: Context, on: Boolean) = prefs(context).edit().putBoolean("auto", on).apply()

    /** Four-button pads are landscape only, and already turn between the two landscape sides. */
    fun orientation(on: Boolean, landscape: Boolean = false) = when {
        landscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        on -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
        else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
}
