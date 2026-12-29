package com.smsagent.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import com.smsagent.R
import com.smsagent.util.ClipboardHelper

/**
 * 可选中文字的通用弹框：标题 + 副标题 + 正文（正文长按可选其中一段复制）。
 * 长按短信卡片看全文、最近状态看详情都用它，样式统一。
 */
object SelectableTextDialog {

    fun show(context: Context, title: String, subtitle: String?, body: String) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_selectable_text, null)
        val titleView = view.findViewById<TextView>(R.id.dialogTitle)
        val subtitleView = view.findViewById<TextView>(R.id.dialogSubtitle)
        val bodyView = view.findViewById<TextView>(R.id.dialogBody)
        titleView.text = title
        if (subtitle.isNullOrBlank()) {
            subtitleView.visibility = View.GONE
        } else {
            subtitleView.text = subtitle
        }
        bodyView.text = body
        val dialog = AuroraDialogs.builder(context)
            .setView(view)
            .setPositiveButton(R.string.sms_dialog_close) { d, _ ->
                Haptics.tick(context)
                d.dismiss()
            }
            .setNeutralButton(R.string.console_copy) { _, _ ->
                ClipboardHelper.copy(
                    context = context,
                    label = "text",
                    text = body,
                    toastMessage = context.getString(R.string.sms_copied),
                )
            }
            .show()
        AuroraDialogs.style(dialog, context)
    }
}
