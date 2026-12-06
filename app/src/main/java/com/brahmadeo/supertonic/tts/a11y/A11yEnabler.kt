package com.brahmadeo.supertonic.tts.a11y

import android.Manifest
import android.content.ComponentName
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

    fun isEnabled(context: Context): Boolean {
        val list = Settings.Secure.getString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val me = component(context)
        return list.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    /** Adds the service to the enabled list, keeping the others. Returns false without the permission. */
    fun enable(context: Context): Boolean {
        if (!canEnable(context)) return false
        return try {
            val cr = context.contentResolver
            val current = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty()
            val me = component(context)
            val entries = current.split(':').filter { it.isNotBlank() }
            if (entries.none { ComponentName.unflattenFromString(it) == me }) {
                val updated = (entries + me.flattenToString()).joinToString(":")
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
