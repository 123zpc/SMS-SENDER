package com.smsagent

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.smsagent.script.CustomScriptEngine
import com.smsagent.sms.IncomingSms
import com.smsagent.sms.SmsInboxHelper
import com.smsagent.state.AgentStateStore
import com.smsagent.state.EventLogStore
import com.smsagent.state.LogCodes
import com.smsagent.ui.AuroraBadges
import com.smsagent.ui.AuroraDialogs
import com.smsagent.ui.Haptics
import com.smsagent.ui.MotionUtils
import com.smsagent.ui.ScriptDocDialog
import com.smsagent.ui.ScriptPresetPickerDialog
import com.smsagent.ui.SystemBarHelper
import com.smsagent.ui.ThemePreferences
import kotlin.concurrent.thread

class ScriptEditorActivity : AppCompatActivity() {

    private lateinit var rootView: View
    private lateinit var editorScroll: ScrollView
    private lateinit var backButton: ImageButton
    private lateinit var presetButton: TextView
    private lateinit var docButton: TextView
    private lateinit var saveButton: TextView
    private lateinit var scriptCodeInfoBtn: ImageButton
    private lateinit var metricsText: TextView
    private lateinit var clearButton: TextView
    private lateinit var codeInput: EditText
    private lateinit var scriptTestInfoBtn: ImageButton
    private lateinit var testBadge: TextView
    private lateinit var testSenderInput: EditText
    private lateinit var testBodyInput: EditText
    private lateinit var dryRunButton: MaterialButton
    private lateinit var liveTestButton: MaterialButton
    private lateinit var testOutputText: TextView

    private var savedSnapshot: String = ""
    private var isRunningTest: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemePreferences.applySavedMode(this)
        super.onCreate(savedInstanceState)
        SystemBarHelper.applyEdgeToEdge(this)

        setContentView(R.layout.activity_script_editor)
        bindViews()
        applyWindowInsets()
        loadInitialValues()
        bindActions()
        registerBackGuard()
    }

    private fun bindViews() {
        rootView = findViewById(R.id.scriptEditorRoot)
        editorScroll = findViewById(R.id.scriptEditorScroll)
        backButton = findViewById(R.id.scriptBackButton)
        presetButton = findViewById(R.id.scriptPresetButton)
        docButton = findViewById(R.id.scriptDocButton)
        saveButton = findViewById(R.id.scriptSaveButton)
        scriptCodeInfoBtn = findViewById(R.id.scriptCodeInfoBtn)
        metricsText = findViewById(R.id.scriptMetricsText)
        clearButton = findViewById(R.id.scriptClearButton)
        codeInput = findViewById(R.id.scriptCodeInput)
        scriptTestInfoBtn = findViewById(R.id.scriptTestInfoBtn)
        testBadge = findViewById(R.id.scriptTestBadge)
        testSenderInput = findViewById(R.id.scriptTestSenderInput)
        testBodyInput = findViewById(R.id.scriptTestBodyInput)
        dryRunButton = findViewById(R.id.scriptDryRunButton)
        liveTestButton = findViewById(R.id.scriptLiveTestButton)
        testOutputText = findViewById(R.id.scriptTestOutputText)
    }

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun loadInitialValues() {
        savedSnapshot = AgentStateStore.getCustomScript(this)
        codeInput.setText(savedSnapshot)
        testSenderInput.setText(AgentStateStore.getScriptTestSender(this))
        testBodyInput.setText(AgentStateStore.getScriptTestBody(this))
        updateMetrics(savedSnapshot)
    }

    private fun bindActions() {
        backButton.setOnClickListener {
            Haptics.tick(this)
            handleBackRequest()
        }
        presetButton.setOnClickListener {
            Haptics.tick(this)
            showPresetPicker()
        }
        docButton.setOnClickListener {
            Haptics.tick(this)
            ScriptDocDialog.show(
                context = this,
                onInsertCode = { snippet -> insertSnippet(snippet) },
            )
        }
        AuroraDialogs.bindInfoButton(scriptCodeInfoBtn, "脚本编写说明") {
            val hasWebhook = AgentStateStore.getRemoteApiTemplate(this).isNotBlank()
            val webhookLine = if (hasWebhook) {
                "当前已检测到 Webhook 模板，脚本中可直接调用 webhook.send() 复用模板地址。"
            } else {
                "当前尚未配置 Webhook 模板；若需使用 webhook.send()，请先在「配置 → Webhook 模板」中保存地址。"
            }
            "• 点击右上角「模板」可预览并载入预设脚本，点击「文档」可查看完整 API 与示例。\n" +
                "• 自定义脚本模式优先级高于 Webhook 模板，保存后自动切换为脚本转发。\n" +
                "• $webhookLine\n" +
                "• 支持接收短信（含双卡卡槽）以及在「关于 → 应用通知转发」中勾选的第三方应用通知。"
        }
        AuroraDialogs.bindInfoButton(scriptTestInfoBtn, "调试与运行测试") {
            "• 模拟运行：拦截所有网络请求，仅在下方输出构造好的请求地址、请求体与 log() 日志，不会真正发送。\n" +
                "• 真实测试：实际调用脚本中的 Webhook / HTTP 接口，用于验证签名与服务器返回。\n" +
                "• 测试不会写入正式转发统计，也不会影响真实短信记录。"
        }
        saveButton.setOnClickListener {
            saveScript(finishAfter = false)
        }
        clearButton.setOnClickListener {
            Haptics.tick(this)
            if (codeInput.text.isNullOrEmpty()) return@setOnClickListener
            val dialog = AuroraDialogs.builder(this)
                .setTitle("清空脚本内容")
                .setMessage("确定清空当前编辑框里的全部脚本代码吗？")
                .setPositiveButton("清空") { _, _ ->
                    Haptics.destructive(this)
                    codeInput.setText("")
                }
                .setNegativeButton("取消") { _, _ ->
                    Haptics.tick(this)
                }
                .show()
            AuroraDialogs.style(dialog, this, destructivePositive = true)
        }

        dryRunButton.setOnClickListener { runScriptTest(dryRun = true) }
        liveTestButton.setOnClickListener { runScriptTest(dryRun = false) }

        MotionUtils.attachPressSpring(presetButton, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(docButton, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(saveButton, pressedScale = 0.94f, hapticPress = true)
        MotionUtils.attachPressSpring(clearButton, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(dryRunButton, hapticPress = true)
        MotionUtils.attachPressSpring(liveTestButton, hapticPress = true)

        codeInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                updateMetrics(s?.toString().orEmpty())
            }
        })

        val snippets = listOf(
            R.id.snippetSmsBody to "sms.body",
            R.id.snippetSmsSender to "sms.sender",
            R.id.snippetSmsTime to "sms.time",
            R.id.snippetSmsSim to "sms.simLabel",
            R.id.snippetSmsType to "sms.type",
            R.id.snippetWebhookSend to """webhook.send({ title: "短信提醒", body: sms.body })""",
            R.id.snippetHttpPost to """http.post("https://example.com/webhook", { sender: sms.sender, body: sms.body })""",
            R.id.snippetHttpGet to """http.get("https://example.com/api?msg=" + utils.urlEncode(sms.body))""",
            R.id.snippetConfigUrl to "config.apiUrl",
            R.id.snippetSkip to """return { skip: true, reason: "已忽略" };""",
            R.id.snippetLog to """log("调试:", sms.sender);""",
            R.id.snippetHmac to """utils.hmacSha256Base64("secret", "message")""",
        )
        snippets.forEach { (viewId, snippet) ->
            val chip = findViewById<TextView>(viewId)
            chip.setOnClickListener {
                Haptics.detent(this)
                insertSnippet(snippet)
            }
            MotionUtils.attachPressSpring(chip, pressedScale = 0.94f)
        }
    }

    private fun registerBackGuard() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackRequest()
            }
        })
    }

    private fun hasUnsavedChanges(): Boolean {
        return codeInput.text?.toString().orEmpty() != savedSnapshot
    }

    private fun handleBackRequest() {
        if (!hasUnsavedChanges()) {
            finish()
            return
        }
        val dialog = AuroraDialogs.builder(this)
            .setTitle("未保存的修改")
            .setMessage("当前脚本有未保存的改动，是否保存后退出？")
            .setPositiveButton("保存并退出") { _, _ ->
                saveScript(finishAfter = true)
            }
            .setNegativeButton("放弃") { _, _ ->
                Haptics.tick(this)
                finish()
            }
            .setNeutralButton("继续编辑") { _, _ ->
                Haptics.tick(this)
            }
            .show()
        AuroraDialogs.style(dialog, this)
    }

    private fun updateMetrics(content: String) {
        val lines = if (content.isEmpty()) 0 else content.count { it == '\n' } + 1
        metricsText.text = "$lines 行 · ${content.length} 字符"
    }

    private fun insertSnippet(snippet: String) {
        val editable = codeInput.text ?: return
        val start = codeInput.selectionStart.coerceAtLeast(0)
        val end = codeInput.selectionEnd.coerceAtLeast(0)
        val min = minOf(start, end)
        val max = maxOf(start, end)
        editable.replace(min, max, snippet)
        codeInput.setSelection(min + snippet.length)
        codeInput.requestFocus()
    }

    private fun showPresetPicker() {
        ScriptPresetPickerDialog.show(
            context = this,
            hasExistingCode = codeInput.text?.toString().orEmpty().isNotBlank(),
        ) { selected ->
            codeInput.setText(selected.code)
            codeInput.setSelection(0)
            Toast.makeText(this, "已载入模板：${selected.title}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveScript(finishAfter: Boolean) {
        val code = codeInput.text?.toString().orEmpty()
        if (code.isBlank()) {
            Haptics.error(this)
            Toast.makeText(this, "脚本内容不能为空", Toast.LENGTH_SHORT).show()
            return
        }
        AgentStateStore.saveCustomScript(this, code)
        AgentStateStore.setCustomScriptEnabled(this, true)
        savedSnapshot = code
        SmsInboxHelper.syncLatestObservedSmsIdAsync(this, onlyIfUnset = true)

        EventLogStore.append(
            this,
            "配置",
            LogCodes.CFG_SCRIPT_SAVED,
            "已保存自定义脚本（共 ${code.length} 字），并切换为脚本转发模式",
        )
        Haptics.success(this)
        Toast.makeText(this, "已保存并启用自定义脚本", Toast.LENGTH_SHORT).show()
        if (finishAfter) {
            finish()
        }
    }

    private fun runScriptTest(dryRun: Boolean) {
        if (isRunningTest) return
        val script = codeInput.text?.toString().orEmpty()
        if (script.isBlank()) {
            Haptics.error(this)
            Toast.makeText(this, "请先编写或载入脚本", Toast.LENGTH_SHORT).show()
            return
        }

        val sender = testSenderInput.text?.toString()?.trim().orEmpty().ifBlank { "10086" }
        val body = testBodyInput.text?.toString().orEmpty()
        AgentStateStore.saveScriptTestSender(this, sender)
        AgentStateStore.saveScriptTestBody(this, body)

        Haptics.tick(this)
        isRunningTest = true
        dryRunButton.isEnabled = false
        liveTestButton.isEnabled = false
        AuroraBadges.apply(
            testBadge,
            if (dryRun) "模拟中…" else "请求中…",
            AuroraBadges.Tone.NEUTRAL,
        )
        testOutputText.text = if (dryRun) "正在执行模拟运行…" else "正在执行真实测试请求…"

        val testSms = IncomingSms.fromRaw(
            sender = sender,
            body = body,
            receivedAtMillis = System.currentTimeMillis(),
        )
        val configuredApiUrl = AgentStateStore.getRemoteApiTemplate(this)

        thread(name = "sms-script-test") {
            val result = CustomScriptEngine.execute(
                script = script,
                sms = testSms,
                source = "SCRIPT_TEST",
                configuredApiUrl = configuredApiUrl,
                dryRun = dryRun,
            )
            val report = CustomScriptEngine.formatTestReport(result)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                isRunningTest = false
                dryRunButton.isEnabled = true
                liveTestButton.isEnabled = true
                testOutputText.text = report

                when {
                    result.skipped -> {
                        Haptics.tick(this)
                        AuroraBadges.apply(testBadge, "已忽略", AuroraBadges.Tone.WARN)
                    }
                    result.successful -> {
                        Haptics.success(this)
                        AuroraBadges.apply(
                            testBadge,
                            if (dryRun) "模拟成功" else "测试成功",
                            AuroraBadges.Tone.SUCCESS,
                        )
                    }
                    else -> {
                        Haptics.error(this)
                        AuroraBadges.apply(testBadge, "运行失败", AuroraBadges.Tone.DANGER)
                    }
                }
                editorScroll.post { editorScroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
    }
}
