package com.smsagent.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.OvershootInterpolator

/**
 * Glowing rounded bar chart drawn directly on Canvas.
 * Staggers bar heights smoothly on entry and highlights active slots.
 */
class HourlyBarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var values: List<Int> = List(12) { 0 }
    private var labels: List<String> = listOf("00", "02", "04", "06", "08", "10", "12", "14", "16", "18", "20", "22")
    private var animProgress: Float = 1f
    private var animator: ValueAnimator? = null

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val emptySlotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#24334F")
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#2E60A5FA")
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#6E7E99")
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val glowRect = RectF()

    init {
        labelPaint.textSize = 9.5f * resources.displayMetrics.scaledDensity
    }

    fun setData(slotCounts: List<Int>, slotLabels: List<String>? = null, animate: Boolean = true) {
        values = if (slotCounts.isEmpty()) List(12) { 0 } else slotCounts
        if (slotLabels != null && slotLabels.size == values.size) {
            labels = slotLabels
        }
        if (animate) {
            animateIn()
        } else {
            animProgress = 1f
            invalidate()
        }
    }

    fun animateIn() {
        animator?.cancel()
        if (!MotionUtils.isAnimationEnabled()) {
            animProgress = 1f
            invalidate()
            return
        }
        animProgress = 0f
        animator = ValueAnimator.ofFloat(0f, 1.25f).apply {
            duration = 640L
            interpolator = OvershootInterpolator(0.9f)
            addUpdateListener { a ->
                animProgress = a.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        barPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            h.toFloat(),
            Color.parseColor("#93C5FD"),
            Color.parseColor("#2563EB"),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || values.isEmpty()) return

        val density = resources.displayMetrics.density
        val labelSpace = 16f * density
        val topPad = 6f * density
        val chartBottom = h - labelSpace
        val maxBarH = (chartBottom - topPad).coerceAtLeast(10f)
        val count = values.size
        val slotW = w / count
        val barW = (slotW * 0.48f).coerceIn(5f * density, 16f * density)
        val radius = barW * 0.5f
        val maxVal = (values.maxOrNull() ?: 0).coerceAtLeast(1)

        for (i in 0 until count) {
            val cx = slotW * i + slotW * 0.5f
            val countVal = values[i]

            // Stagger factor across bars
            val delay = i * 0.025f
            val localProgress = ((animProgress - delay) / 1.0f).coerceIn(0f, 1f)

            if (countVal <= 0) {
                val stubH = 3.5f * density
                rect.set(cx - barW * 0.5f, chartBottom - stubH, cx + barW * 0.5f, chartBottom)
                canvas.drawRoundRect(rect, radius, radius, emptySlotPaint)
            } else {
                val targetH = (countVal.toFloat() / maxVal.toFloat()) * maxBarH
                val barH = (targetH * localProgress).coerceAtLeast(6f * density)
                val top = (chartBottom - barH).coerceAtLeast(topPad)

                glowRect.set(
                    cx - barW * 0.85f,
                    (top - 3f * density).coerceAtLeast(0f),
                    cx + barW * 0.85f,
                    chartBottom,
                )
                glowPaint.alpha = (55 * localProgress).toInt()
                canvas.drawRoundRect(glowRect, radius * 1.4f, radius * 1.4f, glowPaint)

                rect.set(cx - barW * 0.5f, top, cx + barW * 0.5f, chartBottom)
                canvas.drawRoundRect(rect, radius, radius, barPaint)
            }

            if (i % 2 == 0 && i < labels.size) {
                canvas.drawText(labels[i], cx, h - 2f * density, labelPaint)
            }
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }
}
