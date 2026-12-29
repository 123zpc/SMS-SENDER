package com.smsagent.state

import android.content.Context
import com.smsagent.ui.Haptics
import com.smsagent.ui.ThemePreferences
import com.smsagent.update.UpdatePreferences
import com.smsagent.util.TimeFormatter
import org.json.JSONArray
import org.json.JSONObject

/**
 * Exports and imports all user-configurable SMS-SENDER settings as a portable JSON backup.
 */
object ConfigBackupManager {

    private const val SCHEMA_VERSION = 1

    data class ImportResult(
        val summary: String,
        val themeChanged: Boolean,
    )

    fun exportJson(context: Context): String {
        val allowed = AgentStateStore.getNotificationAllowedPackages(context).sorted()
        val root = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("exportedAt", TimeFormatter.format(System.currentTimeMillis()))
            put("remoteApiTemplate", AgentStateStore.getRemoteApiTemplate(context))
            put("customScriptEnabled", AgentStateStore.isCustomScriptEnabled(context))
            put("customScript", AgentStateStore.getCustomScript(context))
            put("scriptTestSender", AgentStateStore.getScriptTestSender(context))
            put("scriptTestBody", AgentStateStore.getScriptTestBody(context))
            put("notificationForwardEnabled", AgentStateStore.isNotificationForwardEnabled(context))
            put("notificationAllowedPackages", JSONArray(allowed))
            put("themeMode", ThemePreferences.getThemeMode(context))
            put("hapticsEnabled", Haptics.isEnabled(context))
            put("autoCheckUpdate", UpdatePreferences.isAutoCheckEnabled(context))
        }
        return root.toString(2)
    }

    fun importJson(context: Context, rawJson: String): ImportResult {
        val root = JSONObject(rawJson.trim())
        val restoredItems = mutableListOf<String>()
        var themeChanged = false

        if (root.has("remoteApiTemplate")) {
            val api = root.optString("remoteApiTemplate", "").trim()
            if (api.isEmpty()) {
                AgentStateStore.saveRemoteApiTemplate(context, "")
            } else {
                require(AgentStateStore.isValidHttpUrl(api)) { "备份文件中的 Webhook 地址格式无效" }
                AgentStateStore.saveBarkApiUrl(context, api)
            }
            restoredItems += "Webhook 模板"
        }
        if (root.has("customScript")) {
            AgentStateStore.saveCustomScript(context, root.optString("customScript", ""))
            restoredItems += "自定义脚本"
        }
        if (root.has("customScriptEnabled")) {
            AgentStateStore.setCustomScriptEnabled(context, root.optBoolean("customScriptEnabled", false))
            restoredItems += "转发模式"
        }
        if (root.has("scriptTestSender")) {
            AgentStateStore.saveScriptTestSender(context, root.optString("scriptTestSender", ""))
        }
        if (root.has("scriptTestBody")) {
            AgentStateStore.saveScriptTestBody(context, root.optString("scriptTestBody", ""))
        }
        if (root.has("notificationAllowedPackages")) {
            val arr = root.optJSONArray("notificationAllowedPackages") ?: JSONArray()
            val pkgs = buildSet {
                for (i in 0 until arr.length()) {
                    val pkg = arr.optString(i, "").trim()
                    if (pkg.isNotEmpty()) add(pkg)
                }
            }
            AgentStateStore.setNotificationAllowedPackages(context, pkgs)
            restoredItems += "通知应用范围"
        }
        if (root.has("notificationForwardEnabled")) {
            AgentStateStore.setNotificationForwardEnabled(
                context,
                root.optBoolean("notificationForwardEnabled", false),
            )
            restoredItems += "通知转发开关"
        }
        if (root.has("themeMode")) {
            val newTheme = root.optInt("themeMode", ThemePreferences.getThemeMode(context))
            if (newTheme != ThemePreferences.getThemeMode(context)) {
                ThemePreferences.setThemeMode(context, newTheme)
                themeChanged = true
            }
            restoredItems += "外观主题"
        }
        if (root.has("hapticsEnabled")) {
            Haptics.setEnabled(context, root.optBoolean("hapticsEnabled", true))
        }
        if (root.has("autoCheckUpdate")) {
            UpdatePreferences.setAutoCheckEnabled(context, root.optBoolean("autoCheckUpdate", true))
        }

        val summary = if (restoredItems.isEmpty()) {
            "备份文件未包含可识别的配置项"
        } else {
            "已恢复：${restoredItems.distinct().joinToString("、")}"
        }
        EventLogStore.append(context, "配置", LogCodes.CFG_BACKUP_IMPORTED, summary)
        return ImportResult(summary = summary, themeChanged = themeChanged)
    }
}
