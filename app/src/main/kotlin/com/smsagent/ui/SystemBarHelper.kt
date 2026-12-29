package com.smsagent.ui

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import androidx.core.view.WindowCompat

/**
 * Shared edge-to-edge system bar configuration matching the active light/dark theme.
 */
object SystemBarHelper {

    @Suppress("DEPRECATION")
    fun applyEdgeToEdge(activity: Activity) {
        val window = activity.window
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val isNightMode =
            (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isNightMode
            isAppearanceLightNavigationBars = !isNightMode
        }
    }
}
