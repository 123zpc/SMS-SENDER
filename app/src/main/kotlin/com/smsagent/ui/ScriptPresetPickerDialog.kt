package com.smsagent.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.smsagent.R
import com.smsagent.script.PresetTone
import com.smsagent.script.ScriptPreset
import com.smsagent.script.ScriptPresets

/**
 * Rich card-based script preset picker with obvious load affordance, capability tags,
 * expandable syntax-highlighted code preview, and overwrite confirmation guard.
 */
object ScriptPresetPickerDialog {

    fun show(
        context: Context,
        hasExistingCode: Boolean,
        onSelect: (ScriptPreset) -> Unit,
    ) {
        val inflater = LayoutInflater.from(context)
        val root = inflater.inflate(R.layout.dialog_script_preset_picker, null)
        val scroll = root.findViewById<MaxHeightScrollView>(R.id.presetPickerScroll)
        val container = root.findViewById<LinearLayout>(R.id.presetListContainer)
        scroll.maxHeightPx = (context.resources.displayMetrics.heightPixels * 0.56f).toInt()

        val dialog = AuroraDialogs.builder(context)
            .setView(root)
            .setNegativeButton("取消") { _, _ -> Haptics.tick(context) }
            .show()
        AuroraDialogs.style(dialog, context)

        val density = context.resources.displayMetrics.density
        ScriptPresets.all.forEach { preset ->
            val card = inflater.inflate(R.layout.item_script_preset, container, false)
            val cardRoot = card.findViewById<View>(R.id.presetCardRoot)
            val badge = card.findViewById<TextView>(R.id.presetCategoryBadge)
            val loadBtn = card.findViewById<View>(R.id.presetLoadButton)
            val title = card.findViewById<TextView>(R.id.presetTitleText)
            val subtitle = card.findViewById<TextView>(R.id.presetSubtitleText)
            val tagsRow = card.findViewById<LinearLayout>(R.id.presetTagsRow)
            val previewToggle = card.findViewById<TextView>(R.id.presetPreviewToggle)
            val codeWrap = card.findViewById<HorizontalScrollView>(R.id.presetCodePreviewWrap)
            val codeText = card.findViewById<TextView>(R.id.presetCodePreviewText)

            badge.text = preset.category
            when (preset.tone) {
                PresetTone.EMERALD -> {
                    badge.setBackgroundResource(R.drawable.pill_emerald)
                    badge.setTextColor(ContextCompat.getColor(context, R.color.aurora_emerald))
                }
                PresetTone.AMBER -> {
                    badge.setBackgroundResource(R.drawable.status_pill_warn)
                    badge.setTextColor(ContextCompat.getColor(context, R.color.aurora_amber))
                }
                PresetTone.ACCENT -> {
                    badge.setBackgroundResource(R.drawable.pill_glacier)
                    badge.setTextColor(ContextCompat.getColor(context, R.color.aurora_accent_dark))
                }
            }

            title.text = preset.title
            subtitle.text = preset.subtitle

            preset.tags.forEachIndexed { idx, tag ->
                val chip = TextView(context).apply {
                    text = tag
                    textSize = 10.5f
                    setTextColor(ContextCompat.getColor(context, R.color.aurora_text_secondary))
                    setBackgroundResource(R.drawable.segmented_track_bg)
                    setPadding((8 * density).toInt(), (3 * density).toInt(), (8 * density).toInt(), (3 * density).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (idx > 0) marginStart = (6 * density).toInt()
                    }
                }
                tagsRow.addView(chip)
            }

            var highlighted = false
            previewToggle.setOnClickListener {
                Haptics.tick(context)
                val showCode = codeWrap.visibility != View.VISIBLE
                if (showCode && !highlighted) {
                    codeText.text = CodeHighlighter.highlightJs(context, preset.code)
                    highlighted = true
                }
                codeWrap.visibility = if (showCode) View.VISIBLE else View.GONE
                previewToggle.text = if (showCode) "收起代码" else "预览代码"
            }

            val chooseAction = {
                Haptics.tick(context)
                if (hasExistingCode) {
                    val confirm = AuroraDialogs.builder(context)
                        .setTitle("覆盖当前脚本？")
                        .setMessage("载入模板「${preset.title}」将覆盖当前编辑框中的代码，确定继续吗？")
                        .setPositiveButton("覆盖载入") { _, _ ->
                            Haptics.confirm(context)
                            dialog.dismiss()
                            onSelect(preset)
                        }
                        .setNegativeButton("取消") { _, _ -> Haptics.tick(context) }
                        .show()
                    AuroraDialogs.style(confirm, context)
                } else {
                    Haptics.confirm(context)
                    dialog.dismiss()
                    onSelect(preset)
                }
            }
            cardRoot.setOnClickListener { chooseAction() }
            loadBtn.setOnClickListener { chooseAction() }
            MotionUtils.attachPressSpring(cardRoot, pressedScale = 0.985f)
            MotionUtils.attachPressSpring(loadBtn, pressedScale = 0.94f)
            MotionUtils.attachPressSpring(previewToggle, pressedScale = 0.94f)

            container.addView(card)
        }
    }
}
