package com.smsagent.state

import android.content.Context
import android.net.Uri
import java.util.Locale

data class NotificationDispatchState(
    val messageCount: Int,
    val messageSignature: Int,
    val updatedAtMillis: Long,
)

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
    private const val KEY_NOTIFICATION_STATE_PREFIX = "notification_dispatch_state:"
    private const val NOTIFICATION_STATE_TTL_MILLIS = 6 * 60 * 60 * 1000L
    private const val DEFAULT_SCRIPT_TEST_SENDER = "10086"
    private const val DEFAULT_SCRIPT_TEST_BODY =
        "【示例通知】尊敬的用户，您尾号 8848 的账户收到一笔入账 128.50 元，流水号 642918。"

    fun saveRemoteApiTemplate(context: Context, template: String): Boolean {
        return prefs(context)
            .edit()
            .putString(KEY_REMOTE_API_TEMPLATE, template)
            .commit()
    }

    fun getRemoteApiTemplate(context: Context): String {
        return prefs(context).getString(KEY_REMOTE_API_TEMPLATE, null)
            ?: getBarkApiUrl(context)
    }

    fun saveBarkApiUrl(context: Context, url: String): Boolean {
        return saveRemoteApiTemplate(context, url) && prefs(context)
            .edit()
            .putString(KEY_BARK_API_URL, url)
            .commit()
    }

    fun getBarkApiUrl(context: Context): String {
        return prefs(context).getString(KEY_BARK_API_URL, "").orEmpty()
    }

    fun isCustomScriptEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_CUSTOM_SCRIPT_ENABLED, false)
    }

    fun setCustomScriptEnabled(context: Context, enabled: Boolean): Boolean {
        return prefs(context)
            .edit()
            .putBoolean(KEY_CUSTOM_SCRIPT_ENABLED, enabled)
            .commit()
    }

    fun getCustomScript(context: Context): String {
        return prefs(context).getString(KEY_CUSTOM_SCRIPT_CODE, "").orEmpty()
    }

    fun saveCustomScript(context: Context, script: String): Boolean {
        return prefs(context)
            .edit()
            .putString(KEY_CUSTOM_SCRIPT_CODE, script)
            .commit()
    }

    fun getScriptTestSender(context: Context): String {
        return prefs(context).getString(KEY_SCRIPT_TEST_SENDER, DEFAULT_SCRIPT_TEST_SENDER)
            ?.ifBlank { DEFAULT_SCRIPT_TEST_SENDER }
            ?: DEFAULT_SCRIPT_TEST_SENDER
    }

    fun saveScriptTestSender(context: Context, sender: String): Boolean {
        return prefs(context)
            .edit()
            .putString(KEY_SCRIPT_TEST_SENDER, sender)
            .commit()
    }

    fun getScriptTestBody(context: Context): String {
        return prefs(context).getString(KEY_SCRIPT_TEST_BODY, DEFAULT_SCRIPT_TEST_BODY)
            ?.ifBlank { DEFAULT_SCRIPT_TEST_BODY }
            ?: DEFAULT_SCRIPT_TEST_BODY
    }

    fun saveScriptTestBody(context: Context, body: String): Boolean {
        return prefs(context)
            .edit()
            .putString(KEY_SCRIPT_TEST_BODY, body)
            .commit()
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

    fun saveLastTriggerTime(context: Context, timeMillis: Long): Boolean {
        return prefs(context)
            .edit()
            .putLong(KEY_LAST_TRIGGER_TIME, timeMillis)
            .commit()
    }

    fun getLastTriggerTime(context: Context): Long {
        return prefs(context).getLong(KEY_LAST_TRIGGER_TIME, 0L)
    }

    fun saveLastForwardResult(context: Context, result: String): Boolean {
        return prefs(context)
            .edit()
            .putString(KEY_LAST_FORWARD_RESULT, result)
            .commit()
    }

    fun getLastForwardResult(context: Context): String {
        return prefs(context).getString(KEY_LAST_FORWARD_RESULT, "").orEmpty()
    }

    fun saveLastObservedSmsId(context: Context, smsId: Long): Boolean {
        return prefs(context)
            .edit()
            .putLong(KEY_LAST_OBSERVED_SMS_ID, smsId)
            .commit()
    }

    fun getLastObservedSmsId(context: Context): Long {
        return prefs(context).getLong(KEY_LAST_OBSERVED_SMS_ID, 0L)
    }

    fun getIgnoredSmsIds(context: Context): Set<Long> {
        val raw = prefs(context).getStringSet(KEY_IGNORED_SMS_IDS, emptySet()).orEmpty()
        return raw.mapNotNull { it.toLongOrNull() }.toSet()
    }

    fun isSmsIgnored(context: Context, systemSmsId: Long): Boolean {
        return systemSmsId in getIgnoredSmsIds(context)
    }

    fun addIgnoredSmsIds(context: Context, ids: Collection<Long>): Boolean {
        if (ids.isEmpty()) return true
        val prefs = prefs(context)
        val updated = HashSet(prefs.getStringSet(KEY_IGNORED_SMS_IDS, emptySet()).orEmpty())
        ids.forEach { updated.add(it.toString()) }
        return prefs.edit()
            .putStringSet(KEY_IGNORED_SMS_IDS, updated)
            .commit()
    }

    fun removeIgnoredSmsIds(context: Context, ids: Collection<Long>): Boolean {
        if (ids.isEmpty()) return true
        val prefs = prefs(context)
        val updated = HashSet(prefs.getStringSet(KEY_IGNORED_SMS_IDS, emptySet()).orEmpty())
        ids.forEach { updated.remove(it.toString()) }
        return prefs.edit()
            .putStringSet(KEY_IGNORED_SMS_IDS, updated)
            .commit()
    }

    fun nextDispatchTraceId(context: Context): Long {
        val prefs = prefs(context)
        val nextValue = prefs.getLong(KEY_DISPATCH_TRACE_COUNTER, 0L) + 1L
        prefs.edit()
            .putLong(KEY_DISPATCH_TRACE_COUNTER, nextValue)
            .commit()
        return nextValue
    }

    fun saveNotificationDispatchState(
        context: Context,
        slotKey: String,
        state: NotificationDispatchState,
    ): Boolean {
        return prefs(context)
            .edit()
            .putString(notificationStateKey(slotKey), encodeNotificationState(state))
            .commit()
    }

    fun getNotificationDispatchState(
        context: Context,
        slotKey: String,
    ): NotificationDispatchState? {
        val prefs = prefs(context)
        val storedValue = prefs.getString(notificationStateKey(slotKey), null) ?: return null
        val state = decodeNotificationState(storedValue) ?: run {
            clearNotificationDispatchState(context, slotKey)
            return null
        }
        if (System.currentTimeMillis() - state.updatedAtMillis > NOTIFICATION_STATE_TTL_MILLIS) {
            clearNotificationDispatchState(context, slotKey)
            return null
        }
        return state
    }

    fun clearNotificationDispatchState(context: Context, slotKey: String): Boolean {
        return prefs(context)
            .edit()
            .remove(notificationStateKey(slotKey))
            .commit()
    }

    private fun notificationStateKey(slotKey: String): String {
        return KEY_NOTIFICATION_STATE_PREFIX + slotKey
    }

    private fun encodeNotificationState(state: NotificationDispatchState): String {
        return listOf(
            state.messageCount.toString(),
            state.messageSignature.toString(),
            state.updatedAtMillis.toString(),
        ).joinToString(separator = "|")
    }

    private fun decodeNotificationState(value: String): NotificationDispatchState? {
        val parts = value.split("|")
        if (parts.size != 3) {
            return null
        }

        val messageCount = parts[0].toIntOrNull() ?: return null
        val messageSignature = parts[1].toIntOrNull() ?: return null
        val updatedAtMillis = parts[2].toLongOrNull() ?: return null
        return NotificationDispatchState(
            messageCount = messageCount,
            messageSignature = messageSignature,
            updatedAtMillis = updatedAtMillis,
        )
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
