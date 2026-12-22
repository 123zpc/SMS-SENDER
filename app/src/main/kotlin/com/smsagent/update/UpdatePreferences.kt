package com.smsagent.update

import android.content.Context

object UpdatePreferences {

    private const val PREFS_NAME = "sms_agent_update_prefs"
    private const val KEY_AUTO_CHECK_ENABLED = "auto_check_enabled"
    private const val KEY_LAST_CHECK_AT = "last_check_at"
    private const val KEY_SKIPPED_TAG = "skipped_tag"
    private const val AUTO_CHECK_INTERVAL_MILLIS = 12 * 60 * 60 * 1000L

    fun isAutoCheckEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_AUTO_CHECK_ENABLED, true)
    }

    fun setAutoCheckEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_CHECK_ENABLED, enabled).apply()
    }

    fun getLastCheckAt(context: Context): Long {
        return prefs(context).getLong(KEY_LAST_CHECK_AT, 0L)
    }

    fun markCheckedNow(context: Context) {
        prefs(context).edit().putLong(KEY_LAST_CHECK_AT, System.currentTimeMillis()).apply()
    }

    fun shouldAutoCheckNow(context: Context): Boolean {
        if (!isAutoCheckEnabled(context)) return false
        val elapsed = System.currentTimeMillis() - getLastCheckAt(context)
        return elapsed >= AUTO_CHECK_INTERVAL_MILLIS || elapsed < 0L
    }

    fun getSkippedTag(context: Context): String {
        return prefs(context).getString(KEY_SKIPPED_TAG, "").orEmpty()
    }

    fun skipTag(context: Context, tagName: String) {
        prefs(context).edit().putString(KEY_SKIPPED_TAG, tagName).apply()
    }

    fun clearSkippedTag(context: Context) {
        prefs(context).edit().remove(KEY_SKIPPED_TAG).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
