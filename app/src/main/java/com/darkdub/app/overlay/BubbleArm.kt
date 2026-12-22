package com.darkdub.app.overlay

import android.content.Context
import android.os.Build
import android.provider.Settings

object BubbleArm {
    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("darkdub_bubble", Context.MODE_PRIVATE)

    fun arm(context: Context) {
        try { prefs(context).edit().putBoolean("armed", true).apply() } catch (e: Exception) { }
    }

    fun disarm(context: Context) {
        try { prefs(context).edit().putBoolean("armed", false).apply() } catch (e: Exception) { }
    }

    fun isArmed(context: Context): Boolean =
        try { prefs(context).getBoolean("armed", false) } catch (e: Exception) { false }

    fun canDrawOverlay(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
}
