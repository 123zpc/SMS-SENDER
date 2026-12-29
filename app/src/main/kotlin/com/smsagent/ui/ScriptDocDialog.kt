package com.smsagent.ui

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.smsagent.R
import com.smsagent.script.ScriptDocSection
import com.smsagent.script.ScriptDocSnippet
import com.smsagent.script.ScriptPresets
import com.smsagent.util.ClipboardHelper

/**
 * Structured developer documentation dialog with segmented tabs, API signature cards,
 * syntax-highlighted code snippets, copy, and one-tap insert into the editor.
 */
object ScriptDocDialog {

    fun show(
        context: Context,
        onInsertCode: ((String) -> Unit)? = null,
    ) {
        val root = LayoutInflater.from(context).inflate(R.layout.dialog_script_doc, null)
        val segmented = root.findViewById<AuroraSegmentedControl>(R.id.scriptDocSegmented)
        val scroll = root.findViewById<MaxHeightScrollView>(R.id.scriptDocScroll)
        val content = root.findViewById<LinearLayout>(R.id.scriptDocContent)
        scroll.maxHeightPx = (context.resources.displayMetrics.heightPixels * 0.56f).toInt()

        val tabs = ScriptPresets.docTabs
        val dialog = AuroraDialogs.builder(context)
            .setView(root)
            .setPositiveButton("关闭") { d, _ ->
                Haptics.tick(context)
                d.dismiss()
            }
            .show()
        AuroraDialogs.style(dialog, context)

        fun renderTab(index: Int) {
            content.removeAllViews()
            scroll.scrollTo(0, 0)
            val tab = tabs.getOrNull(index) ?: return
            tab.sections.forEachIndexed { i, section ->
                content.addView(
                    buildSectionCard(
                        context = context,
                        section = section,
                        isLast = i == tab.sections.lastIndex,
                        onInsert = onInsertCode?.let { cb ->
                            { code: String ->
                                cb(code)
                                Toast.makeText(context, "已插入示例代码到光标处", Toast.LENGTH_SHORT).show()
                                dialog.dismiss()
                            }
                        },
                    ),
                )
            }
        }

        segmented.setItems(tabs.map { it.label }, selectedIndex = 0)
        segmented.onItemSelected = { index -> renderTab(index) }
        renderTab(0)
    }

    private fun buildSectionCard(
        context: Context,
        section: ScriptDocSection,
        isLast: Boolean,
        onInsert: ((String) -> Unit)?,
    ): View {
        val density = context.resources.displayMetrics.density
        val pad = (13 * density).toInt()

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.aurora_input_well_bg)
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (!isLast) bottomMargin = (10 * density).toInt()
            }
        }

        card.addView(TextView(context).apply {
            text = section.title
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(ContextCompat.getColor(context, R.color.aurora_text_primary))
        })

        section.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
            card.addView(TextView(context).apply {
                text = sub
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setLineSpacing(2f * density, 1f)
                setTextColor(ContextCompat.getColor(context, R.color.aurora_text_secondary))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = (4 * density).toInt() }
            })
        }

        section.highlightNote?.takeIf { it.isNotBlank() }?.let { note ->
            val noteBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.aurora_note_callout_bg)
                setPadding((11 * density).toInt(), (9 * density).toInt(), (11 * density).toInt(), (9 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = (8 * density).toInt() }
            }
            noteBox.addView(TextView(context).apply {
                text = note
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setLineSpacing(2.5f * density, 1f)
                setTextColor(ContextCompat.getColor(context, R.color.aurora_accent_dark))
            })
            card.addView(noteBox)
        }

        section.members.forEachIndexed { idx, member ->
            if (idx > 0 || section.subtitle != null || section.highlightNote != null) {
                card.addView(View(context).apply {
                    setBackgroundColor(ContextCompat.getColor(context, R.color.aurora_divider))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (0.75f * density).toInt().coerceAtLeast(1),
                    ).apply {
                        topMargin = (9 * density).toInt()
                        bottomMargin = (9 * density).toInt()
                    }
                })
            } else {
                card.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(1, (8 * density).toInt())
                })
            }

            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }

            topRow.addView(TextView(context).apply {
                text = member.signature
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(ContextCompat.getColor(context, R.color.aurora_code_builtin))
                setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                ).apply { marginEnd = (8 * density).toInt() }
            })

            topRow.addView(TextView(context).apply {
                text = member.kind
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.aurora_text_secondary))
                setBackgroundResource(R.drawable.segmented_active_bg)
                setPadding((7 * density).toInt(), (2 * density).toInt(), (7 * density).toInt(), (2 * density).toInt())
            })

            card.addView(topRow)
            card.addView(TextView(context).apply {
                text = member.description
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setLineSpacing(2f * density, 1f)
                setTextColor(ContextCompat.getColor(context, R.color.aurora_text_secondary))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = (3 * density).toInt() }
            })
        }

        section.snippet?.let { snippet ->
            card.addView(buildSnippetBlock(context, snippet, onInsert))
        }

        return card
    }

    private fun buildSnippetBlock(
        context: Context,
        snippet: ScriptDocSnippet,
        onInsert: ((String) -> Unit)?,
    ): View {
        val density = context.resources.displayMetrics.density
        val wrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.console_card_bg)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = (10 * density).toInt() }
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((12 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (6 * density).toInt())
        }
        header.addView(TextView(context).apply {
            text = snippet.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.aurora_text_secondary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        val copyBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.pill_secondary_soft)
            foreground = ContextCompat.getDrawable(context, R.drawable.rounded_ripple_stadium)
            isClickable = true
            isFocusable = true
            setPadding((8 * density).toInt(), (3 * density).toInt(), (8 * density).toInt(), (3 * density).toInt())
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_copy_24)
                setColorFilter(ContextCompat.getColor(context, R.color.aurora_accent_dark))
                layoutParams = LinearLayout.LayoutParams((12 * density).toInt(), (12 * density).toInt()).apply {
                    marginEnd = (3 * density).toInt()
                }
            })
            addView(TextView(context).apply {
                text = "复制"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.aurora_accent_dark))
            })
            setOnClickListener {
                ClipboardHelper.copy(
                    context = context,
                    label = snippet.title,
                    text = snippet.code,
                    toastMessage = "已复制示例代码",
                )
            }
        }
        MotionUtils.attachPressSpring(copyBtn, pressedScale = 0.94f)
        header.addView(copyBtn)

        if (snippet.insertable && onInsert != null) {
            val insertBtn = TextView(context).apply {
                text = "插入"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.aurora_cta_text))
                setBackgroundResource(R.drawable.pill_white_primary)
                foreground = ContextCompat.getDrawable(context, R.drawable.rounded_ripple_stadium)
                isClickable = true
                isFocusable = true
                setPadding((10 * density).toInt(), (3 * density).toInt(), (10 * density).toInt(), (3 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = (6 * density).toInt() }
                setOnClickListener {
                    Haptics.confirm(context)
                    onInsert(snippet.code)
                }
            }
            MotionUtils.attachPressSpring(insertBtn, pressedScale = 0.94f)
            header.addView(insertBtn)
        }

        wrap.addView(header)
        wrap.addView(View(context).apply {
            setBackgroundColor(ContextCompat.getColor(context, R.color.aurora_divider))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (0.75f * density).toInt().coerceAtLeast(1),
            )
        })

        val codeScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
        }
        codeScroll.addView(TextView(context).apply {
            text = CodeHighlighter.highlightJs(context, snippet.code)
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setLineSpacing(3f * density, 1f)
            setTextColor(ContextCompat.getColor(context, R.color.console_text))
            setTextIsSelectable(true)
            setPadding((12 * density).toInt(), (10 * density).toInt(), (12 * density).toInt(), (11 * density).toInt())
        })
        wrap.addView(codeScroll)
        return wrap
    }
}
