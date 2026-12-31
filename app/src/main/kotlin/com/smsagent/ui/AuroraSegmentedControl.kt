package com.smsagent.ui

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.smsagent.R

/**
 * Reusable segmented tab switcher supporting two unified Aurora surface levels:
 * - cardWell (0): inside cards/dialogs (uses segmented_track_bg)
 * - canvasBar (1): directly on page canvas (uses segmented_canvas_track_bg)
 */
class AuroraSegmentedControl @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    var selectedIndex: Int = 0
        private set

    var onItemSelected: ((Int) -> Unit)? = null

    private val itemViews = mutableListOf<TextView>()
    private var segmentTextSizePx: Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        12.5f,
        resources.displayMetrics,
    )
    private var surfaceStyle: Int = SURFACE_CARD_WELL

    init {
        orientation = HORIZONTAL
        val pad = (3f * resources.displayMetrics.density).toInt()
        setPadding(pad, pad, pad, pad)

        if (attrs != null) {
            val ta = context.obtainStyledAttributes(attrs, R.styleable.AuroraSegmentedControl)
            try {
                surfaceStyle = ta.getInt(
                    R.styleable.AuroraSegmentedControl_auroraSurfaceStyle,
                    SURFACE_CARD_WELL,
                )
                segmentTextSizePx = ta.getDimension(
                    R.styleable.AuroraSegmentedControl_auroraSegmentTextSize,
                    segmentTextSizePx,
                )
            } finally {
                ta.recycle()
            }
        }
        applySurfaceBackground()
    }

    fun setSurfaceStyle(style: Int) {
        if (surfaceStyle != style) {
            surfaceStyle = style
            applySurfaceBackground()
        }
    }

    fun setItems(labels: List<String>, selectedIndex: Int = 0) {
        removeAllViews()
        itemViews.clear()
        val safeSelected = if (labels.isEmpty()) 0 else selectedIndex.coerceIn(0, labels.lastIndex)
        this.selectedIndex = safeSelected

        labels.forEachIndexed { index, label ->
            val tv = TextView(context).apply {
                layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_PX, segmentTextSizePx)
                isClickable = true
                isFocusable = true
                foreground = ContextCompat.getDrawable(context, R.drawable.rounded_ripple_small)
                setOnClickListener {
                    if (this@AuroraSegmentedControl.selectedIndex == index) return@setOnClickListener
                    Haptics.detent(context)
                    setSelectedIndex(index, notify = true)
                }
            }
            MotionUtils.attachPressSpring(tv, pressedScale = 0.96f)
            itemViews.add(tv)
            addView(tv)
        }
        refreshSelectionVisuals()
    }

    fun setItemLabel(index: Int, text: String) {
        itemViews.getOrNull(index)?.text = text
    }

    fun setSelectedIndex(index: Int, notify: Boolean = false) {
        if (itemViews.isEmpty()) return
        val clamped = index.coerceIn(0, itemViews.lastIndex)
        val changed = clamped != selectedIndex
        selectedIndex = clamped
        refreshSelectionVisuals()
        if (notify && changed) {
            onItemSelected?.invoke(clamped)
        }
    }

    private fun applySurfaceBackground() {
        setBackgroundResource(
            if (surfaceStyle == SURFACE_CANVAS_BAR) {
                R.drawable.segmented_canvas_track_bg
            } else {
                R.drawable.segmented_track_bg
            },
        )
    }

    private fun refreshSelectionVisuals() {
        val activeText = ContextCompat.getColor(context, R.color.aurora_accent)
        val inactiveText = ContextCompat.getColor(context, R.color.aurora_text_secondary)
        itemViews.forEachIndexed { index, view ->
            val selected = index == selectedIndex
            if (selected) {
                view.setBackgroundResource(R.drawable.segmented_active_bg)
                view.setTextColor(activeText)
                view.setTypeface(null, Typeface.BOLD)
            } else {
                view.background = null
                view.setTextColor(inactiveText)
                view.setTypeface(null, Typeface.NORMAL)
            }
        }
    }

    companion object {
        const val SURFACE_CARD_WELL = 0
        const val SURFACE_CANVAS_BAR = 1
    }
}
