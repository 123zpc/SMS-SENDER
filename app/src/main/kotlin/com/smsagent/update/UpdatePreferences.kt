package com.smsagent.update

import android.content.Context
import android.os.Build

object UpdatePreferences {

    private const val PREFS_NAME = "sms_agent_update_prefs"
    private const val KEY_AUTO_CHECK_ENABLED = "auto_check_enabled"
    private const val KEY_LAST_CHECK_AT = "last_check_at"
    private const val KEY_SKIPPED_TAG = "skipped_tag"
    private const val KEY_CACHED_ETAG = "cached_etag"
    private const val KEY_CACHED_BODY = "cached_body"
    private const val KEY_RATE_LIMIT_RESET_AT = "rate_limit_reset_at"
    private const val KEY_LAST_SEEN_VERSION_CODE = "last_seen_version_code"
    private const val KEY_DL_TAG = "download_tag"
    private const val KEY_DL_URL = "download_url"
    private const val KEY_DL_TOTAL_BYTES = "download_total_bytes"
    private const val KEY_DL_SHA256 = "download_sha256"
    private const val AUTO_CHECK_INTERVAL_MILLIS = 12 * 60 * 60 * 1000L
    const val MANUAL_MIN_INTERVAL_MILLIS = 30 * 60 * 1000L

    data class DownloadMeta(
        val tagName: String,
        val url: String,
        val totalBytes: Long,
        val sha256: String?,
    )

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

    fun getCachedEtag(context: Context): String? {
        return prefs(context).getString(KEY_CACHED_ETAG, null)
    }

    fun getCachedBody(context: Context): String? {
        return prefs(context).getString(KEY_CACHED_BODY, null)
    }

    fun saveCachedRelease(context: Context, etag: String?, body: String) {
        prefs(context).edit()
            .putString(KEY_CACHED_ETAG, etag)
            .putString(KEY_CACHED_BODY, body)
            .apply()
    }

    fun getRateLimitResetAt(context: Context): Long {
        return prefs(context).getLong(KEY_RATE_LIMIT_RESET_AT, 0L)
    }

    fun saveRateLimitResetAt(context: Context, resetAtMillis: Long) {
        prefs(context).edit().putLong(KEY_RATE_LIMIT_RESET_AT, resetAtMillis).apply()
    }

    fun saveDownloadMeta(
        context: Context,
        tag: String,
        url: String,
        totalBytes: Long,
        sha256: String?,
    ) {
        prefs(context).edit()
            .putString(KEY_DL_TAG, tag)
            .putString(KEY_DL_URL, url)
            .putLong(KEY_DL_TOTAL_BYTES, totalBytes)
            .putString(KEY_DL_SHA256, sha256)
            .apply()
    }

    fun getDownloadMeta(context: Context): DownloadMeta? {
        val sp = prefs(context)
        val tag = sp.getString(KEY_DL_TAG, null)?.takeIf { it.isNotBlank() } ?: return null
        val url = sp.getString(KEY_DL_URL, null)?.takeIf { it.isNotBlank() } ?: return null
        val total = sp.getLong(KEY_DL_TOTAL_BYTES, 0L)
        val sha256 = sp.getString(KEY_DL_SHA256, null)?.takeIf { it.isNotBlank() }
        return DownloadMeta(tagName = tag, url = url, totalBytes = total, sha256 = sha256)
    }

    fun clearDownloadMeta(context: Context) {
        prefs(context).edit()
            .remove(KEY_DL_TAG)
            .remove(KEY_DL_URL)
            .remove(KEY_DL_TOTAL_BYTES)
            .remove(KEY_DL_SHA256)
            .apply()
    }

    /** 上次成功检查在 30 分钟以内：手动点检查时直接用缓存，不再发请求。 */
    fun isManualCheckTooSoon(context: Context): Boolean {
        val last = getLastCheckAt(context)
        if (last <= 0L) return false
        val elapsed = System.currentTimeMillis() - last
        return elapsed in 0 until MANUAL_MIN_INTERVAL_MILLIS
    }

    /** 上次启动时记下的版本号（0 表示从没记过，即首次安装）。 */
    fun getLastSeenVersionCode(context: Context): Long {
        return prefs(context).getLong(KEY_LAST_SEEN_VERSION_CODE, 0L)
    }

    fun setLastSeenVersionCode(context: Context, code: Long) {
        prefs(context).edit().putLong(KEY_LAST_SEEN_VERSION_CODE, code).apply()
    }

    @Suppress("DEPRECATION")
    fun currentVersionCode(context: Context): Long {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                info.versionCode.toLong()
            }
        } catch (_: Exception) {
            0L
        }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
