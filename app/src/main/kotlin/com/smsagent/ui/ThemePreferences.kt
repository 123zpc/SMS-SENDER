package com.smsagent.ui

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/**
 * 主题模式：跟随系统 / 浅色 / 深色。
 * 通过 AppCompatDelegate 全局生效，切换后调用 Activity.recreate() 重新加载
 * values-night 下的深色色板与主题。
 */
object ThemePreferences {

    const val MODE_SYSTEM = 0
    const val MODE_LIGHT = 1
    const val MODE_DARK = 2

    private const val PREFS_NAME = "sms_agent_theme_prefs"
    private const val KEY_THEME_MODE = "theme_mode"

    fun getThemeMode(context: Context): Int {
        return prefs(context).getInt(KEY_THEME_MODE, MODE_SYSTEM)
    }

    fun setThemeMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_THEME_MODE, mode).apply()
    }

    fun applySavedMode(context: Context) {
        AppCompatDelegate.setDefaultNightMode(toNightMode(getThemeMode(context)))
    }

    fun toNightMode(mode: Int): Int = when (mode) {
        MODE_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
        MODE_DARK -> AppCompatDelegate.MODE_NIGHT_YES
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
