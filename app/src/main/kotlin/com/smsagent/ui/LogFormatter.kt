package com.smsagent.ui

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import androidx.core.content.ContextCompat
import com.smsagent.R

/**
 * Formats plain-text EventLogStore console output with semantic colors and typography
 * for display only. Raw copy/export text remains clean plain text.
 */
object LogFormatter {

    private val HEADER_REGEX =
        Regex("""^(#\d+\s+\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2})\s+(\[[^\]]+\])(.*)$""")

    fun format(context: Context, rawConsoleText: String): CharSequence {
        if (rawConsoleText.isBlank()) return rawConsoleText

        val metaColor = ContextCompat.getColor(context, R.color.aurora_text_tertiary)
        val bodyDefaultColor = ContextCompat.getColor(context, R.color.console_text)
        val accentColor = ContextCompat.getColor(context, R.color.aurora_accent)
        val indigoColor = ContextCompat.getColor(context, R.color.aurora_indigo)
        val emeraldColor = ContextCompat.getColor(context, R.color.aurora_emerald)
        val amberColor = ContextCompat.getColor(context, R.color.aurora_amber)
        val roseColor = ContextCompat.getColor(context, R.color.aurora_rose)

        val blocks = rawConsoleText.split("\n\n")
        val builder = SpannableStringBuilder()

        blocks.forEachIndexed { index, block ->
            if (index > 0) builder.append("\n\n")
            if (block.isEmpty()) return@forEachIndexed

            val newlineIdx = block.indexOf('\n')
            val header = if (newlineIdx >= 0) block.substring(0, newlineIdx) else block
            val body = if (newlineIdx >= 0) block.substring(newlineIdx + 1) else ""

            val match = HEADER_REGEX.matchEntire(header)
            var isError = false

            if (match != null) {
                val metaText = match.groupValues[1]
                val tagText = match.groupValues[2]
                val restText = match.groupValues[3]
                val tagName = tagText.removePrefix("[").removeSuffix("]")
                val code = tagName.substringAfter("·", "").trim()

                isError = if (code.isNotEmpty()) {
                    code.startsWith("E")
                } else {
                    containsAny(body, "失败", "异常", "缺少", "错误", "未授权")
                }

                val tagColor = if (code.isNotEmpty()) {
                    when {
                        code.startsWith("E") -> roseColor
                        code in setOf("F200", "C101", "C102", "S101", "S102") -> emeraldColor
                        code == "R200" && !body.contains("未送达") && !body.contains("失败") -> emeraldColor
                        code == "R200" || code in setOf("F204", "F102", "S103", "S104", "S105") || code.startsWith("R1") -> amberColor
                        code == "F201" || code == "U100" -> indigoColor
                        else -> accentColor
                    }
                } else {
                    when {
                        isError -> roseColor
                        containsAny(body, "成功", "已保存", "已启动", "已注册", "已对齐", "已记录") -> emeraldColor
                        tagName == "RetryWorker" ||
                            tagName == "忽略" ||
                            containsAny(body, "跳过", "已忽略", "补发", "去重", "看门狗", "划掉", "上限", "未注册", "未初始化", "已停止") -> amberColor
                        tagName == "输入" || tagName == "脚本" -> indigoColor
                        else -> accentColor
                    }
                }

                val metaStart = builder.length
                builder.append(metaText)
                builder.setSpan(
                    ForegroundColorSpan(metaColor),
                    metaStart,
                    builder.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                builder.setSpan(
                    RelativeSizeSpan(0.92f),
                    metaStart,
                    builder.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )

                builder.append(' ')

                val tagStart = builder.length
                builder.append(tagText)
                builder.setSpan(
                    ForegroundColorSpan(tagColor),
                    tagStart,
                    builder.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                builder.setSpan(
                    StyleSpan(Typeface.BOLD),
                    tagStart,
                    builder.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )

                if (restText.isNotEmpty()) {
                    val restStart = builder.length
                    builder.append(restText)
                    builder.setSpan(
                        ForegroundColorSpan(metaColor),
                        restStart,
                        builder.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            } else {
                isError = containsAny(body, "失败", "异常", "缺少", "错误", "未授权")
                val headerStart = builder.length
                builder.append(header)
                builder.setSpan(
                    ForegroundColorSpan(metaColor),
                    headerStart,
                    builder.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }

            if (newlineIdx >= 0) {
                builder.append('\n')
                val bodyStart = builder.length
                builder.append(body)
                builder.setSpan(
                    ForegroundColorSpan(if (isError) roseColor else bodyDefaultColor),
                    bodyStart,
                    builder.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }

        return builder
    }

    private fun containsAny(text: String, vararg keywords: String): Boolean {
        for (keyword in keywords) {
            if (text.contains(keyword)) return true
        }
        return false
    }
}
