package com.smsagent.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.ScrollView
import kotlin.math.min

/**
 * ScrollView capped at [maxHeightPx] so long content inside dialogs scrolls smoothly
 * without pushing action buttons off screen.
 */
class MaxHeightScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : ScrollView(context, attrs, defStyleAttr) {

    var maxHeightPx: Int = (320f * resources.displayMetrics.density).toInt()
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cappedSpec = when (MeasureSpec.getMode(heightMeasureSpec)) {
            MeasureSpec.AT_MOST -> {
                val cap = min(MeasureSpec.getSize(heightMeasureSpec), maxHeightPx)
                MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST)
            }
            MeasureSpec.UNSPECIFIED -> MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
            else -> heightMeasureSpec
        }
        super.onMeasure(widthMeasureSpec, cappedSpec)
    }
}
