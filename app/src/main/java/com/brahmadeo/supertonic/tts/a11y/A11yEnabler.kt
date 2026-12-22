package com.brahmadeo.supertonic.tts.a11y

import android.Manifest
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log

/**
 * Turns the screen reader's accessibility service on without the Accessibility settings screen.
 * Needs WRITE_SECURE_SETTINGS, which only adb or Shizuku can grant:
 * `adb shell pm grant <package> android.permission.WRITE_SECURE_SETTINGS`
 */
object A11yEnabler {

    fun component(context: Context) = ComponentName(context, ScreenReaderService::class.java)

    fun canEnable(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    private fun entries(cr: ContentResolver): List<String> =
        Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').filter { it.isNotBlank() }

    fun isEnabled(context: Context): Boolean {
        val me = component(context)
        return entries(context.contentResolver).any { ComponentName.unflattenFromString(it) == me }
    }

    /** Adds the service to the enabled list, keeping the others. Returns false without the permission. */
    fun enable(context: Context): Boolean {
        if (!canEnable(context)) return false
        return try {
            val cr = context.contentResolver
            if (!isEnabled(context)) {
                val updated = (entries(cr) + component(context).flattenToString()).joinToString(":")
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, updated)
            }
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            true
        } catch (e: Exception) {
            Log.w("A11yEnabler", "enable failed", e)
            false
        }
    }
}
