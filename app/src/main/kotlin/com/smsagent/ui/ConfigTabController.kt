package com.smsagent.ui

import android.content.Intent
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.smsagent.R
import com.smsagent.ScriptEditorActivity
import com.smsagent.dispatcher.SmsDispatcher
import com.smsagent.dispatcher.SmsSource
import com.smsagent.sms.IncomingSms
import com.smsagent.sms.SmsInboxHelper
import com.smsagent.state.AgentStateStore
import com.smsagent.state.EventLogStore
import com.smsagent.state.LogCodes
import com.smsagent.util.MiuiPermissionHelper
import com.smsagent.util.TimeFormatter
import kotlin.concurrent.thread

/**
 * Manages Tab 0 (Config): stats hero card, forwarding mode switcher,
 * Webhook template editor, custom script preview, test send, and manual retry bar.
 */
class ConfigTabController(
    private val activity: AppCompatActivity,
    private val onRefreshStatusIndicators: () -> Unit,
    private val onRequestPermissions: () -> Unit,
    private val onReloadAnalytics: (animateCharts: Boolean) -> Unit,
    private val onHistoryUpdated: () -> Unit,
    private val onOpenAppSettings: () -> Unit,
    private val onOpenMiuiSettings: () -> Unit,
    private val hasSmsPermissions: () -> Boolean,
    private val hasPostNotificationsPermission: () -> Boolean,
) {

    private lateinit var configContentColumn: ViewGroup
    private lateinit var configAlertBanner: View
    private lateinit var configAlertBannerText: TextView
    private lateinit var heroOnlineDot: View
    private lateinit var todayForwardCount: TextView
    private lateinit var lastTriggerValue: TextView
    private lateinit var sparklineAreaView: SparklineAreaView
    private lateinit var successRateValue: TextView
    private lateinit var lastForwardCard: View
    private lateinit var lastForwardResultValue: TextView
    private lateinit var retryFailedBar: View
    private lateinit var retryFailedText: TextView
    private lateinit var retryFailedButton: TextView
    private lateinit var forwardConfigInfoBtn: ImageButton
    private lateinit var forwardModeSegmented: AuroraSegmentedControl
    private lateinit var webhookTemplatePanel: ViewGroup
    private lateinit var customScriptPanel: ViewGroup
    private lateinit var scriptEngineInfoBtn: ImageButton
    private lateinit var scriptStatusBadge: TextView
    private lateinit var scriptPreviewCard: View
    private lateinit var scriptPreviewText: TextView
    private lateinit var barkApiInputLayout: TextInputLayout
    private lateinit var barkApiInput: TextInputEditText
    private lateinit var forwardPrimaryActionButton: MaterialButton
    private lateinit var sendTestForwardButton: MaterialButton
    private lateinit var openAppSettingsRow: View
    private lateinit var appSettingsInfoBtn: ImageButton
    private lateinit var miuiQuickRow: View
    private lateinit var openMiuiQuickRow: View
    private lateinit var miuiQuickInfoBtn: ImageButton
    private lateinit var miuiQuickBadge: TextView

    private var lastForwardRendered: String = ""
    private var forwardHapticsArmed: Boolean = false
    private var isRetryingFailed: Boolean = false
    private var isSendingTest: Boolean = false

    val onlineDotView: View
        get() = heroOnlineDot

    fun bindViews() {
        configContentColumn = activity.findViewById(R.id.configContentColumn)
        configAlertBanner = activity.findViewById(R.id.configAlertBanner)
        configAlertBannerText = activity.findViewById(R.id.configAlertBannerText)
        heroOnlineDot = activity.findViewById(R.id.heroOnlineDot)
        todayForwardCount = activity.findViewById(R.id.todayForwardCount)
        lastTriggerValue = activity.findViewById(R.id.lastTriggerValue)
        sparklineAreaView = activity.findViewById(R.id.sparklineAreaView)
        successRateValue = activity.findViewById(R.id.successRateValue)
        lastForwardCard = activity.findViewById(R.id.lastForwardCard)
        lastForwardResultValue = activity.findViewById(R.id.lastForwardResultValue)
        retryFailedBar = activity.findViewById(R.id.retryFailedBar)
        retryFailedText = activity.findViewById(R.id.retryFailedText)
        retryFailedButton = activity.findViewById(R.id.retryFailedButton)
        forwardConfigInfoBtn = activity.findViewById(R.id.forwardConfigInfoBtn)
        forwardModeSegmented = activity.findViewById(R.id.forwardModeSegmented)
        webhookTemplatePanel = activity.findViewById(R.id.webhookTemplatePanel)
        customScriptPanel = activity.findViewById(R.id.customScriptPanel)
        scriptEngineInfoBtn = activity.findViewById(R.id.scriptEngineInfoBtn)
        scriptStatusBadge = activity.findViewById(R.id.scriptStatusBadge)
        scriptPreviewCard = activity.findViewById(R.id.scriptPreviewCard)
        scriptPreviewText = activity.findViewById(R.id.scriptPreviewText)
        barkApiInputLayout = activity.findViewById(R.id.barkApiInputLayout)
        barkApiInput = activity.findViewById(R.id.barkApiInput)
        forwardPrimaryActionButton = activity.findViewById(R.id.forwardPrimaryActionButton)
        sendTestForwardButton = activity.findViewById(R.id.sendTestForwardButton)
        openAppSettingsRow = activity.findViewById(R.id.openAppSettingsRow)
        appSettingsInfoBtn = activity.findViewById(R.id.appSettingsInfoBtn)
        miuiQuickRow = activity.findViewById(R.id.miuiQuickRow)
        openMiuiQuickRow = activity.findViewById(R.id.openMiuiQuickRow)
        miuiQuickInfoBtn = activity.findViewById(R.id.miuiQuickInfoBtn)
        miuiQuickBadge = activity.findViewById(R.id.miuiQuickBadge)
    }

    fun setup() {
        barkApiInput.setText(AgentStateStore.getRemoteApiTemplate(activity))
        barkApiInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (barkApiInputLayout.error != null) {
                    barkApiInputLayout.error = null
                }
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        forwardModeSegmented.setItems(
            labels = listOf(
                activity.getString(R.string.mode_webhook_template),
                activity.getString(R.string.mode_custom_script),
            ),
            selectedIndex = if (AgentStateStore.isCustomScriptEnabled(activity)) 1 else 0,
        )
        forwardModeSegmented.onItemSelected = { index ->
            setForwardMode(useScript = index == 1)
        }
        forwardPrimaryActionButton.setOnClickListener {
            if (AgentStateStore.isCustomScriptEnabled(activity)) {
                Haptics.tick(activity)
                openScriptEditor()
            } else {
                saveBarkApiUrl()
            }
        }
        sendTestForwardButton.setOnClickListener { sendTestForward() }
        scriptPreviewCard.setOnClickListener {
            Haptics.tick(activity)
            openScriptEditor()
        }
        retryFailedButton.setOnClickListener { retryFailedMessagesNow() }
        openAppSettingsRow.setOnClickListener {
            Haptics.tick(activity)
            onOpenAppSettings()
        }

        AuroraDialogs.bindInfoButton(forwardConfigInfoBtn, "转发配置说明") {
            "• Webhook 模板：填入接收地址并保存，点击下方变量（{title} / {sender} / {body} / {time} / {sim}）可插入到光标位置。\n" +
                "• 自定义脚本：使用 JavaScript 解析、过滤短信或应用通知并自定义请求。\n" +
                "• 两种模式以当前切换的标签为准；切换到自定义脚本后，脚本内仍可调用 webhook.send() 复用已保存的 Webhook 模板地址。"
        }
        AuroraDialogs.bindInfoButton(scriptEngineInfoBtn, "JavaScript 脚本引擎") {
            "• 当前以自定义脚本为准，优先级高于 Webhook 模板。\n" +
                "• 可在脚本内自由提取内容、忽略消息、调用 http.post() / http.get()，或通过 webhook.send() 复用模板页保存的地址。\n" +
                "• 同时支持短信（含双卡卡槽 sms.simLabel）与「关于 → 应用通知转发」中勾选的应用通知。"
        }
        AuroraDialogs.bindInfoButton(appSettingsInfoBtn, "系统权限与后台管理") {
            "跳转至系统应用详情页，可用于手动管理短信权限、通知权限、自启动以及后台省电策略，降低被系统回收的概率。"
        }
        val miuiInfoMessage =
            "小米 / MIUI / HyperOS 设备默认会拦截验证码、服务提醒等通知类短信，需开启「通知类短信」权限后才能完整接收并自动转发。"
        AuroraDialogs.bindInfoButton(miuiQuickInfoBtn, "通知类短信（MIUI）") { miuiInfoMessage }

        MotionUtils.attachPressSpring(forwardPrimaryActionButton, hapticPress = true)
        MotionUtils.attachPressSpring(sendTestForwardButton, hapticPress = true)
        MotionUtils.attachPressSpring(scriptPreviewCard, pressedScale = 0.985f)
        MotionUtils.attachPressSpring(retryFailedButton, hapticPress = true)
        MotionUtils.attachPressSpring(openAppSettingsRow, pressedScale = 0.988f)
        MotionUtils.attachPressSpring(configAlertBanner, pressedScale = 0.98f)

        val placeholderBindings = listOf(
            R.id.chipTitle to "{title}",
            R.id.chipSender to "{sender}",
            R.id.chipBody to "{body}",
            R.id.chipTime to "{time}",
            R.id.chipSim to "{sim}",
        )
        placeholderBindings.forEach { (viewId, token) ->
            val chip = activity.findViewById<TextView>(viewId)
            chip.setOnClickListener {
                Haptics.detent(activity)
                insertPlaceholder(token)
            }
            MotionUtils.attachPressSpring(chip, pressedScale = 0.94f)
        }

        if (MiuiPermissionHelper.isMiuiDevice()) {
            miuiQuickRow.visibility = View.VISIBLE
            openMiuiQuickRow.setOnClickListener {
                Haptics.tick(activity)
                onOpenMiuiSettings()
            }
            // 整行都能点：只绑内层行时，点分隔线附近那块区域没反应。
            miuiQuickRow.setOnClickListener {
                Haptics.tick(activity)
                onOpenMiuiSettings()
            }
            MotionUtils.attachPressSpring(openMiuiQuickRow, pressedScale = 0.988f)
        }

        configAlertBanner.setOnClickListener {
            Haptics.tick(activity)
            when {
                !hasSmsPermissions() || !hasPostNotificationsPermission() ->
                    onRequestPermissions()
                AgentStateStore.isCustomScriptEnabled(activity) ->
                    openScriptEditor()
                else ->
                    barkApiInput.requestFocus()
            }
        }

        // 最近状态：默认只显示成功 / 失败 / 已忽略；点一下或长按都弹出具体原因，
        // 卡片本身不再展开变高。
        lastForwardCard.setOnClickListener {
            Haptics.tick(activity)
            showLastForwardDetailDialog()
        }
        lastForwardCard.setOnLongClickListener {
            Haptics.confirm(activity)
            showLastForwardDetailDialog()
            true
        }
        MotionUtils.attachPressSpring(lastForwardCard)
    }

    fun armForwardHaptics() {
        forwardHapticsArmed = true
    }

    fun syncApiInputFromStore() {
        barkApiInput.setText(AgentStateStore.getRemoteApiTemplate(activity))
    }

    fun focusMissingConfig() {
        if (AgentStateStore.isCustomScriptEnabled(activity)) {
            openScriptEditor()
        } else {
            barkApiInput.requestFocus()
        }
    }

    fun animateIn() {
        MotionUtils.staggerReveal(configContentColumn, 32L)
        sparklineAreaView.animateIn()
    }

    fun onAnalyticsLoaded(
        todayCount: Int,
        rateText: String,
        slotList: List<Int>,
        pendingOrFailedTotal: Int,
        animateCharts: Boolean,
    ) {
        todayForwardCount.text = todayCount.toString()
        successRateValue.text = rateText
        // 趋势图一直显示：没数据时只画淡淡的坐标轴，占着自适应布局撑出来的高度。
        sparklineAreaView.visibility = View.VISIBLE
        sparklineAreaView.setData(slotList, animate = animateCharts)
        if (pendingOrFailedTotal > 0) {
            retryFailedBar.visibility = View.VISIBLE
            retryFailedText.text = "有 $pendingOrFailedTotal 条待发/失败记录"
        } else {
            retryFailedBar.visibility = View.GONE
        }
    }

    fun render() {
        refreshForwardModeUi()
        onRefreshStatusIndicators()

        val hasSmsPerms = hasSmsPermissions()
        val useScript = AgentStateStore.isCustomScriptEnabled(activity)
        val hasForwardConfig = AgentStateStore.isForwardingConfigured(activity)

        when {
            !hasSmsPerms -> {
                configAlertBanner.visibility = View.VISIBLE
                configAlertBannerText.text = activity.getString(R.string.banner_missing_perm)
            }
            !hasForwardConfig -> {
                configAlertBanner.visibility = View.VISIBLE
                configAlertBannerText.text = activity.getString(
                    if (useScript) R.string.banner_missing_script else R.string.banner_missing_api,
                )
            }
            !hasPostNotificationsPermission() -> {
                configAlertBanner.visibility = View.VISIBLE
                configAlertBannerText.text = "未开启通知权限，后台保活提醒可能被系统隐藏，点此授权"
            }
            else -> {
                configAlertBanner.visibility = View.GONE
            }
        }

        val lastTriggerTime = AgentStateStore.getLastTriggerTime(activity)
        lastTriggerValue.text = if (lastTriggerTime == 0L) {
            activity.getString(R.string.last_trigger_empty)
        } else {
            TimeFormatter.format(lastTriggerTime)
        }

        renderLastForwardResult()

        if (MiuiPermissionHelper.isMiuiDevice()) {
            applyMiuiBadge(miuiQuickBadge, MiuiPermissionHelper.hasNotificationSmsPermission(activity))
        }
    }

    private fun setForwardMode(useScript: Boolean) {
        if (AgentStateStore.isCustomScriptEnabled(activity) == useScript) return
        AgentStateStore.setCustomScriptEnabled(activity, useScript)
        EventLogStore.append(
            activity,
            "配置",
            LogCodes.CFG_MODE_CHANGED,
            if (useScript) "已切换为自定义脚本转发模式" else "已切换为 Webhook 模板转发模式",
        )
        render()
        val activePanel = if (useScript) customScriptPanel else webhookTemplatePanel
        activePanel.animate().cancel()
        activePanel.alpha = 0f
        activePanel.animate().alpha(1f).setDuration(140L).start()
    }

    private fun refreshForwardModeUi() {
        val useScript = AgentStateStore.isCustomScriptEnabled(activity)
        webhookTemplatePanel.animate().cancel()
        customScriptPanel.animate().cancel()
        webhookTemplatePanel.visibility = if (useScript) View.INVISIBLE else View.VISIBLE
        customScriptPanel.visibility = if (useScript) View.VISIBLE else View.INVISIBLE
        webhookTemplatePanel.alpha = if (useScript) 0f else 1f
        customScriptPanel.alpha = if (useScript) 1f else 0f
        webhookTemplatePanel.descendantFocusability = if (useScript) {
            ViewGroup.FOCUS_BLOCK_DESCENDANTS
        } else {
            ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        customScriptPanel.descendantFocusability = if (useScript) {
            ViewGroup.FOCUS_AFTER_DESCENDANTS
        } else {
            ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        if (useScript) {
            if (barkApiInput.hasFocus()) barkApiInput.clearFocus()
            barkApiInputLayout.error = null
        }
        forwardModeSegmented.setSelectedIndex(if (useScript) 1 else 0, notify = false)
        forwardPrimaryActionButton.setText(
            if (useScript) R.string.action_edit_script else R.string.save_remote_api,
        )

        val script = AgentStateStore.getCustomScript(activity).trim()
        if (script.isEmpty()) {
            AuroraBadges.apply(scriptStatusBadge, "未编写", AuroraBadges.Tone.WARN)
            scriptPreviewText.text = activity.getString(R.string.script_empty_preview)
            scriptPreviewText.setTextColor(activity.getColor(R.color.aurora_text_tertiary))
        } else {
            val lineCount = script.count { it == '\n' } + 1
            AuroraBadges.apply(scriptStatusBadge, "已就绪 · $lineCount 行", AuroraBadges.Tone.SUCCESS)
            scriptPreviewText.text = script.lineSequence()
                .filter { it.isNotBlank() }
                .take(2)
                .joinToString("\n")
                .ifBlank { script }
            scriptPreviewText.setTextColor(activity.getColor(R.color.aurora_text_secondary))
        }
    }

    private fun openScriptEditor() {
        activity.startActivity(Intent(activity, ScriptEditorActivity::class.java))
    }

    private fun renderLastForwardResult() {
        val stored = AgentStateStore.getLastForwardResult(activity)
        if (stored.isBlank()) {
            lastForwardResultValue.text = activity.getString(R.string.last_forward_empty)
            lastForwardResultValue.setTextColor(activity.getColor(R.color.aurora_text_secondary))
            lastForwardRendered = ""
            return
        }
        if (stored != lastForwardRendered) {
            if (forwardHapticsArmed) {
                when {
                    stored.startsWith("成功") -> Haptics.success(activity)
                    stored.startsWith("失败") -> Haptics.error(activity)
                    stored.startsWith("已忽略") -> Haptics.tick(activity)
                }
            }
            lastForwardRendered = stored
        }
        val successful = stored.startsWith("成功")
        val failed = stored.startsWith("失败")
        val skipped = stored.startsWith("已忽略")
        lastForwardResultValue.text = when {
            successful -> activity.getString(R.string.last_forward_success)
            failed -> activity.getString(R.string.last_forward_failed)
            skipped -> activity.getString(R.string.last_forward_skipped)
            else -> stored
        }
        lastForwardResultValue.setTextColor(
            activity.getColor(
                when {
                    successful -> R.color.aurora_emerald
                    failed -> R.color.aurora_rose
                    skipped -> R.color.aurora_amber
                    else -> R.color.aurora_text_primary
                },
            ),
        )
    }

    private fun showLastForwardDetailDialog() {
        val stored = lastForwardRendered
        if (stored.isBlank()) return
        val titleRes = when {
            stored.startsWith("成功") -> R.string.last_forward_success
            stored.startsWith("已忽略") -> R.string.last_forward_skipped
            else -> R.string.last_forward_failed
        }
        val codeMatch = Regex("""\[([A-Z]\d{3})\]""").find(stored)
        val subtitle = codeMatch?.groupValues?.get(1)?.let { "日志代码：$it" }
        val detail = stored
            .replace(Regex("""^(?:成功|失败|已忽略)(?:\s*\[[A-Z]\d{3}\])?："""), "")
            .trim()
        SelectableTextDialog.show(
            activity,
            title = activity.getString(titleRes),
            subtitle = subtitle,
            body = detail.ifBlank { stored },
        )
    }

    private fun insertPlaceholder(token: String) {
        val editable = barkApiInput.text ?: return
        val start = barkApiInput.selectionStart.coerceAtLeast(0)
        val end = barkApiInput.selectionEnd.coerceAtLeast(0)
        val min = minOf(start, end)
        val max = maxOf(start, end)
        editable.replace(min, max, token)
        barkApiInput.setSelection(min + token.length)
        barkApiInput.requestFocus()
    }

    private fun saveBarkApiUrl() {
        val value = barkApiInput.text?.toString()?.trim().orEmpty()
        if (!AgentStateStore.isValidHttpUrl(value)) {
            Haptics.error(activity)
            barkApiInputLayout.error = activity.getString(R.string.bark_api_error)
            return
        }

        barkApiInputLayout.error = null
        AgentStateStore.saveRemoteApiTemplate(activity, value)
        SmsInboxHelper.syncLatestObservedSmsIdAsync(activity, onlyIfUnset = false)

        Haptics.success(activity)
        EventLogStore.append(
            activity,
            "配置",
            LogCodes.CFG_API_SAVED,
            activity.getString(R.string.remote_api_saved_log),
        )
        Toast.makeText(activity, R.string.remote_api_saved, Toast.LENGTH_SHORT).show()
        render()
    }

    private fun sendTestForward() {
        if (isSendingTest) return
        val useScript = AgentStateStore.isCustomScriptEnabled(activity)
        if (useScript) {
            if (AgentStateStore.getCustomScript(activity).isBlank()) {
                Haptics.error(activity)
                Toast.makeText(activity, "请先编写并保存自定义脚本", Toast.LENGTH_SHORT).show()
                openScriptEditor()
                return
            }
        } else {
            val draftTemplate = barkApiInput.text?.toString()?.trim().orEmpty()
            val savedTemplate = AgentStateStore.getRemoteApiTemplate(activity).trim()
            if (draftTemplate != savedTemplate) {
                Haptics.error(activity)
                Toast.makeText(activity, "当前 API 地址尚未保存，请先点击保存", Toast.LENGTH_SHORT).show()
                barkApiInput.requestFocus()
                return
            }
            if (!AgentStateStore.isValidHttpUrl(savedTemplate)) {
                Haptics.error(activity)
                Toast.makeText(activity, "请先保存有效的 API 地址", Toast.LENGTH_SHORT).show()
                barkApiInput.requestFocus()
                return
            }
        }
        Haptics.tick(activity)

        isSendingTest = true
        sendTestForwardButton.isEnabled = false
        sendTestForwardButton.text = "发送中…"

        val testSms = IncomingSms.fromRaw(
            sender = "SMS-SENDER",
            body = "这是一条来自 SMS SENDER 的测试转发短信。",
            receivedAtMillis = System.currentTimeMillis(),
        )
        SmsDispatcher.dispatch(activity, testSms, SmsSource.MANUAL) {
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                isSendingTest = false
                sendTestForwardButton.isEnabled = true
                sendTestForwardButton.text = "发送测试转发"
                render()
                onReloadAnalytics(true)
                val resultText = AgentStateStore.getLastForwardResult(activity)
                if (resultText.isNotBlank()) {
                    Toast.makeText(activity, "测试完成：$resultText", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun retryFailedMessagesNow() {
        if (isRetryingFailed) return
        if (!AgentStateStore.isForwardingConfigured(activity)) {
            Haptics.error(activity)
            if (AgentStateStore.isCustomScriptEnabled(activity)) {
                Toast.makeText(activity, "请先编写并保存自定义脚本", Toast.LENGTH_SHORT).show()
                openScriptEditor()
            } else {
                Toast.makeText(activity, "请先保存有效的 API 地址", Toast.LENGTH_SHORT).show()
                barkApiInput.requestFocus()
            }
            return
        }
        Haptics.tick(activity)
        isRetryingFailed = true
        retryFailedButton.isEnabled = false
        retryFailedButton.text = "重试中…"

        thread(name = "sms-manual-retry") {
            val total = runCatching {
                SmsDispatcher.retryPendingMessages(activity, manual = true)
            }.getOrDefault(0)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                isRetryingFailed = false
                retryFailedButton.isEnabled = true
                retryFailedButton.text = "立即重试"
                render()
                onReloadAnalytics(false)
                onHistoryUpdated()
                Toast.makeText(
                    activity,
                    if (total > 0) "已触发 $total 条记录重试，结果见日志" else "当前没有待重试记录",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun applyMiuiBadge(badge: TextView, granted: Boolean?) {
        when (granted) {
            true -> AuroraBadges.apply(badge, activity.getString(R.string.permission_granted), AuroraBadges.Tone.SUCCESS)
            false -> AuroraBadges.apply(badge, activity.getString(R.string.permission_denied), AuroraBadges.Tone.WARN)
            null -> AuroraBadges.apply(badge, activity.getString(R.string.permission_unknown), AuroraBadges.Tone.NEUTRAL)
        }
    }
}
