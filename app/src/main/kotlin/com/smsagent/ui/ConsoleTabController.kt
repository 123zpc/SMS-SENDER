package com.smsagent.ui

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.smsagent.R
import com.smsagent.state.EventLogStore
import com.smsagent.state.LogCodes
import com.smsagent.util.ClipboardHelper
import com.smsagent.util.TimeFormatter

/**
 * Manages Tab 2 (Console / Logs): 24h bar chart, live log rendering, manual note input,
 * clipboard copy, log export, and clear dialog.
 */
class ConsoleTabController(
    private val activity: AppCompatActivity,
    private val requestExportLogCode: Int,
    private val onReloadAnalytics: (animateCharts: Boolean) -> Unit,
) {

    private lateinit var logChartTotalBadge: TextView
    private lateinit var hourlyBarChartView: HourlyBarChartView
    private lateinit var consoleScroll: ScrollView
    private lateinit var consoleOutput: TextView
    private lateinit var consoleInput: EditText
    private lateinit var appendInputButton: MaterialButton
    private lateinit var refreshButton: TextView
    private lateinit var copyButton: TextView
    private lateinit var exportButton: TextView
    private lateinit var clearLogButtonConsole: TextView

    fun bindViews() {
        logChartTotalBadge = activity.findViewById(R.id.logChartTotalBadge)
        hourlyBarChartView = activity.findViewById(R.id.hourlyBarChartView)
        consoleScroll = activity.findViewById(R.id.consoleScroll)
        consoleOutput = activity.findViewById(R.id.consoleOutput)
        consoleInput = activity.findViewById(R.id.consoleInput)
        appendInputButton = activity.findViewById(R.id.appendInputButton)
        refreshButton = activity.findViewById(R.id.refreshButton)
        copyButton = activity.findViewById(R.id.copyButton)
        exportButton = activity.findViewById(R.id.exportButton)
        clearLogButtonConsole = activity.findViewById(R.id.clearLogButtonConsole)
    }

    fun setup() {
        appendInputButton.setOnClickListener { appendManualInput() }
        consoleInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                appendManualInput()
                true
            } else {
                false
            }
        }
        refreshButton.setOnClickListener {
            Haptics.tick(activity)
            renderConsole()
            onReloadAnalytics(true)
        }
        copyButton.setOnClickListener {
            Haptics.tick(activity)
            copyConsole()
        }
        exportButton.setOnClickListener {
            Haptics.tick(activity)
            exportConsole()
        }
        clearLogButtonConsole.setOnClickListener {
            Haptics.tick(activity)
            clearConsole()
        }
        MotionUtils.attachPressSpring(refreshButton, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(copyButton, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(exportButton, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(clearLogButtonConsole, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(appendInputButton, pressedScale = 0.95f, hapticPress = true)
    }

    fun onAnalyticsLoaded(total24h: Int, slotList: List<Int>, animateCharts: Boolean) {
        logChartTotalBadge.text = "$total24h 条"
        hourlyBarChartView.setData(slotList, animate = animateCharts)
    }

    fun animateIn() {
        hourlyBarChartView.animateIn()
    }

    fun renderConsole(scrollToBottom: Boolean = true) {
        val raw = EventLogStore.getConsoleText(activity)
        if (raw.isBlank()) {
            consoleOutput.gravity = Gravity.CENTER
            consoleOutput.typeface = Typeface.SANS_SERIF
            consoleOutput.textSize = 13f
            consoleOutput.setTextColor(activity.getColor(R.color.aurora_text_tertiary))
            consoleOutput.text = activity.getString(R.string.console_empty)
        } else {
            consoleOutput.gravity = Gravity.TOP or Gravity.START
            consoleOutput.typeface = Typeface.MONOSPACE
            consoleOutput.textSize = 11.5f
            consoleOutput.setTextColor(activity.getColor(R.color.console_text))
            consoleOutput.text = LogFormatter.format(activity, raw)
            if (scrollToBottom) {
                consoleScroll.post { consoleScroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
    }

    fun saveConsoleToUri(targetUri: Uri) {
        val text = EventLogStore.getExportText(activity)
        if (text.isBlank()) {
            Toast.makeText(activity, R.string.console_export_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val success = runCatching {
            activity.contentResolver.openOutputStream(targetUri)?.bufferedWriter(Charsets.UTF_8).use { writer ->
                requireNotNull(writer) { "output stream unavailable" }
                writer.write(text)
            }
        }.isSuccess
        if (success) Haptics.success(activity) else Haptics.error(activity)
        Toast.makeText(
            activity,
            if (success) R.string.console_export_success else R.string.console_export_failed,
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun appendManualInput() {
        val text = consoleInput.text?.toString()?.trim().orEmpty()
        if (text.isBlank()) return
        Haptics.tick(activity)
        EventLogStore.append(activity, "备注", LogCodes.USER_NOTE, text)
        consoleInput.text?.clear()
        renderConsole(scrollToBottom = true)
    }

    private fun copyConsole() {
        val text = EventLogStore.getConsoleText(activity)
        if (text.isBlank()) {
            Toast.makeText(activity, R.string.console_empty, Toast.LENGTH_SHORT).show()
            return
        }
        ClipboardHelper.copy(
            context = activity,
            label = activity.getString(R.string.console_title),
            text = text,
            toastMessage = activity.getString(R.string.console_copied),
        )
    }

    private fun clearConsole() {
        if (EventLogStore.getConsoleText(activity).isBlank()) {
            Toast.makeText(activity, R.string.console_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val dialog = AuroraDialogs.builder(activity)
            .setTitle("清空调试日志")
            .setMessage("确定清空当前全部本地调试日志吗？此操作不可撤销。")
            .setPositiveButton("清空") { _, _ ->
                Haptics.destructive(activity)
                EventLogStore.clear(activity)
                renderConsole(scrollToBottom = false)
                Toast.makeText(activity, "日志已清空", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消") { _, _ ->
                Haptics.tick(activity)
            }
            .show()
        AuroraDialogs.style(dialog, activity, destructivePositive = true)
    }

    private fun exportConsole() {
        val text = EventLogStore.getExportText(activity)
        if (text.isBlank()) {
            Toast.makeText(activity, R.string.console_export_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val timestamp = TimeFormatter.format(System.currentTimeMillis())
            .replace(" ", "_")
            .replace(":", "-")
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(
                Intent.EXTRA_TITLE,
                activity.getString(R.string.console_export_default_name, timestamp),
            )
        }
        activity.startActivityForResult(intent, requestExportLogCode)
    }
}
