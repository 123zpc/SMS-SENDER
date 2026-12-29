package com.smsagent

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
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
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.smsagent.script.CustomScriptEngine
import com.smsagent.script.ScriptPresets
import com.smsagent.sms.IncomingSms
import com.smsagent.state.AgentStateStore
import com.smsagent.state.EventLogStore
import com.smsagent.state.LogCodes
import com.smsagent.ui.AuroraDialogs
import com.smsagent.ui.Haptics
import com.smsagent.ui.MotionUtils
import com.smsagent.ui.SelectableTextDialog
import com.smsagent.ui.ThemePreferences
import kotlin.concurrent.thread

class ScriptEditorActivity : AppCompatActivity() {

    private lateinit var rootView: View
    private lateinit var editorScroll: ScrollView
    private lateinit var backButton: ImageButton
    private lateinit var presetButton: TextView
    private lateinit var docButton: TextView
    private lateinit var saveButton: TextView
    private lateinit var metricsText: TextView
    private lateinit var clearButton: TextView
    private lateinit var codeInput: EditText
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
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        val isNightMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isNightMode
            isAppearanceLightNavigationBars = !isNightMode
        }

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
        metricsText = findViewById(R.id.scriptMetricsText)
        clearButton = findViewById(R.id.scriptClearButton)
        codeInput = findViewById(R.id.scriptCodeInput)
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
            SelectableTextDialog.show(
                this,
                title = "自定义脚本 API 说明",
                subtitle = "JavaScript ES6 · Rhino 沙箱",
                body = ScriptPresets.API_REFERENCE_DOC,
            )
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
                    Haptics.confirm(this)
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
        MotionUtils.attachPressSpring(saveButton, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(clearButton, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(dryRunButton)
        MotionUtils.attachPressSpring(liveTestButton)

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
                Haptics.tick(this)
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
        val presets = ScriptPresets.all
        val items = presets.map { "${it.title}\n${it.subtitle}" }.toTypedArray()
        val dialog = AuroraDialogs.builder(this)
            .setTitle("载入脚本模板")
            .setItems(items) { _, index ->
                val selected = presets[index]
                Haptics.confirm(this)
                codeInput.setText(selected.code)
                codeInput.setSelection(0)
                Toast.makeText(this, "已载入模板：${selected.title}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消") { _, _ ->
                Haptics.tick(this)
            }
            .show()
        AuroraDialogs.style(dialog, this)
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
        alignObservedSmsPointerIfNeeded()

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

    private fun alignObservedSmsPointerIfNeeded() {
        if (AgentStateStore.getLastObservedSmsId(this) > 0L) return
        if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) return
        thread(name = "sms-script-pointer-sync") {
            runCatching {
                val uri = Uri.parse("content://sms/inbox")
                contentResolver.query(uri, arrayOf("_id"), null, null, "date DESC")?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val latestId = cursor.getLong(cursor.getColumnIndexOrThrow("_id"))
                        AgentStateStore.saveLastObservedSmsId(this, latestId)
                        EventLogStore.append(
                            this,
                            "配置",
                            LogCodes.CFG_POINTER_SYNCED,
                            "已同步当前最新短信位置，后续只转发新收到的短信",
                        )
                    }
                }
            }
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
        testBadge.text = if (dryRun) "模拟中…" else "请求中…"
        testBadge.setTextColor(getColor(R.color.aurora_text_secondary))
        testBadge.setBackgroundResource(R.drawable.segmented_track_bg)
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
                        testBadge.text = "已忽略"
                        testBadge.setTextColor(getColor(R.color.aurora_amber))
                        testBadge.setBackgroundResource(R.drawable.status_pill_warn)
                    }
                    result.successful -> {
                        Haptics.success(this)
                        testBadge.text = if (dryRun) "模拟成功" else "测试成功"
                        testBadge.setTextColor(getColor(R.color.aurora_emerald))
                        testBadge.setBackgroundResource(R.drawable.pill_emerald)
                    }
                    else -> {
                        Haptics.error(this)
                        testBadge.text = "运行失败"
                        testBadge.setTextColor(getColor(R.color.aurora_rose))
                        testBadge.setBackgroundResource(R.drawable.status_pill_error)
                    }
                }
                editorScroll.post { editorScroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
    }
}
