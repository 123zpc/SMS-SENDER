package com.smsagent.state

import android.content.Context
import android.net.Uri
import java.util.Locale

object AgentStateStore {

    private const val PREFS_NAME = "sms_agent_state"
    private const val KEY_REMOTE_API_TEMPLATE = "remote_api_template"
    private const val KEY_BARK_API_URL = "bark_api_url"
    private const val KEY_CUSTOM_SCRIPT_ENABLED = "custom_script_enabled"
    private const val KEY_CUSTOM_SCRIPT_CODE = "custom_script_code"
    private const val KEY_SCRIPT_TEST_SENDER = "script_test_sender"
    private const val KEY_SCRIPT_TEST_BODY = "script_test_body"
    private const val KEY_LAST_TRIGGER_TIME = "last_sms_received_at"
    private const val KEY_LAST_FORWARD_RESULT = "last_forward_result"
    private const val KEY_LAST_OBSERVED_SMS_ID = "last_observed_sms_id"
    private const val KEY_IGNORED_SMS_IDS = "ignored_sms_ids"
    private const val KEY_DISPATCH_TRACE_COUNTER = "dispatch_trace_counter"
    private const val KEY_LAST_DB_PRUNE_TIME = "last_db_prune_at"
    private const val KEY_NOTIFICATION_FORWARD_ENABLED = "notification_forward_enabled"
    private const val KEY_NOTIFICATION_ALLOWED_PACKAGES = "notification_allowed_packages"
    private const val DEFAULT_SCRIPT_TEST_SENDER = "10086"
    private const val DEFAULT_SCRIPT_TEST_BODY =
        "【示例通知】尊敬的用户，您尾号 8848 的账户收到一笔入账 128.50 元，流水号 642918。"

    private val stateLock = Any()
    private var cachedTraceCounter: Long? = null

    fun saveRemoteApiTemplate(context: Context, template: String) {
        prefs(context)
            .edit()
            .putString(KEY_REMOTE_API_TEMPLATE, template)
            .apply()
    }

    fun getRemoteApiTemplate(context: Context): String {
        return prefs(context).getString(KEY_REMOTE_API_TEMPLATE, null)
            ?: getBarkApiUrl(context)
    }

    fun saveBarkApiUrl(context: Context, url: String) {
        prefs(context)
            .edit()
            .putString(KEY_REMOTE_API_TEMPLATE, url)
            .putString(KEY_BARK_API_URL, url)
            .apply()
    }

    fun getBarkApiUrl(context: Context): String {
        return prefs(context).getString(KEY_BARK_API_URL, "").orEmpty()
    }

    fun isCustomScriptEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_CUSTOM_SCRIPT_ENABLED, false)
    }

    fun setCustomScriptEnabled(context: Context, enabled: Boolean) {
        prefs(context)
            .edit()
            .putBoolean(KEY_CUSTOM_SCRIPT_ENABLED, enabled)
            .apply()
    }

    fun getCustomScript(context: Context): String {
        return prefs(context).getString(KEY_CUSTOM_SCRIPT_CODE, "").orEmpty()
    }

    fun saveCustomScript(context: Context, script: String) {
        prefs(context)
            .edit()
            .putString(KEY_CUSTOM_SCRIPT_CODE, script)
            .apply()
    }

    fun getScriptTestSender(context: Context): String {
        return prefs(context).getString(KEY_SCRIPT_TEST_SENDER, DEFAULT_SCRIPT_TEST_SENDER)
            ?.ifBlank { DEFAULT_SCRIPT_TEST_SENDER }
            ?: DEFAULT_SCRIPT_TEST_SENDER
    }

    fun saveScriptTestSender(context: Context, sender: String) {
        prefs(context)
            .edit()
            .putString(KEY_SCRIPT_TEST_SENDER, sender)
            .apply()
    }

    fun getScriptTestBody(context: Context): String {
        return prefs(context).getString(KEY_SCRIPT_TEST_BODY, DEFAULT_SCRIPT_TEST_BODY)
            ?.ifBlank { DEFAULT_SCRIPT_TEST_BODY }
            ?: DEFAULT_SCRIPT_TEST_BODY
    }

    fun saveScriptTestBody(context: Context, body: String) {
        prefs(context)
            .edit()
            .putString(KEY_SCRIPT_TEST_BODY, body)
            .apply()
    }

    fun isValidHttpUrl(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isBlank() || trimmed.any { it.isWhitespace() }) return false
        val uri = Uri.parse(trimmed)
        val scheme = uri.scheme?.lowercase(Locale.US)
        return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    }

    fun isForwardingConfigured(context: Context): Boolean {
        return if (isCustomScriptEnabled(context)) {
            getCustomScript(context).isNotBlank()
        } else {
            isValidHttpUrl(getRemoteApiTemplate(context))
        }
    }

    fun saveLastTriggerTime(context: Context, timeMillis: Long) {
        prefs(context)
            .edit()
            .putLong(KEY_LAST_TRIGGER_TIME, timeMillis)
            .apply()
    }

    fun getLastTriggerTime(context: Context): Long {
        return prefs(context).getLong(KEY_LAST_TRIGGER_TIME, 0L)
    }

    fun saveLastForwardResult(context: Context, result: String) {
        prefs(context)
            .edit()
            .putString(KEY_LAST_FORWARD_RESULT, result)
            .apply()
    }

    fun getLastForwardResult(context: Context): String {
        return prefs(context).getString(KEY_LAST_FORWARD_RESULT, "").orEmpty()
    }

    fun saveLastObservedSmsId(context: Context, smsId: Long) {
        prefs(context)
            .edit()
            .putLong(KEY_LAST_OBSERVED_SMS_ID, smsId)
            .apply()
    }

    fun getLastObservedSmsId(context: Context): Long {
        return prefs(context).getLong(KEY_LAST_OBSERVED_SMS_ID, 0L)
    }

    fun getLastDbPruneTime(context: Context): Long {
        return prefs(context).getLong(KEY_LAST_DB_PRUNE_TIME, 0L)
    }

    fun saveLastDbPruneTime(context: Context, timeMillis: Long) {
        prefs(context)
            .edit()
            .putLong(KEY_LAST_DB_PRUNE_TIME, timeMillis)
            .apply()
    }

    fun getIgnoredSmsIds(context: Context): Set<Long> {
        val raw = synchronized(stateLock) {
            prefs(context).getStringSet(KEY_IGNORED_SMS_IDS, emptySet()).orEmpty().toList()
        }
        return raw.mapNotNull { it.toLongOrNull() }.toSet()
    }

    fun isSmsIgnored(context: Context, systemSmsId: Long): Boolean {
        return systemSmsId in getIgnoredSmsIds(context)
    }

    fun addIgnoredSmsIds(context: Context, ids: Collection<Long>) {
        if (ids.isEmpty()) return
        synchronized(stateLock) {
            val sp = prefs(context)
            val updated = HashSet(sp.getStringSet(KEY_IGNORED_SMS_IDS, emptySet()).orEmpty())
            ids.forEach { updated.add(it.toString()) }
            sp.edit()
                .putStringSet(KEY_IGNORED_SMS_IDS, updated)
                .apply()
        }
    }

    fun removeIgnoredSmsIds(context: Context, ids: Collection<Long>) {
        if (ids.isEmpty()) return
        synchronized(stateLock) {
            val sp = prefs(context)
            val updated = HashSet(sp.getStringSet(KEY_IGNORED_SMS_IDS, emptySet()).orEmpty())
            ids.forEach { updated.remove(it.toString()) }
            sp.edit()
                .putStringSet(KEY_IGNORED_SMS_IDS, updated)
                .apply()
        }
    }

    fun nextDispatchTraceId(context: Context): Long {
        return synchronized(stateLock) {
            val sp = prefs(context)
            val current = cachedTraceCounter ?: sp.getLong(KEY_DISPATCH_TRACE_COUNTER, 0L)
            val nextValue = current + 1L
            cachedTraceCounter = nextValue
            sp.edit()
                .putLong(KEY_DISPATCH_TRACE_COUNTER, nextValue)
                .apply()
            nextValue
        }
    }

    fun isNotificationForwardEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_NOTIFICATION_FORWARD_ENABLED, false)
    }

    fun setNotificationForwardEnabled(context: Context, enabled: Boolean) {
        prefs(context)
            .edit()
            .putBoolean(KEY_NOTIFICATION_FORWARD_ENABLED, enabled)
            .apply()
    }

    fun getNotificationAllowedPackages(context: Context): Set<String> {
        return HashSet(prefs(context).getStringSet(KEY_NOTIFICATION_ALLOWED_PACKAGES, emptySet()).orEmpty())
    }

    fun setNotificationAllowedPackages(context: Context, packages: Set<String>) {
        prefs(context)
            .edit()
            .putStringSet(KEY_NOTIFICATION_ALLOWED_PACKAGES, HashSet(packages))
            .apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
