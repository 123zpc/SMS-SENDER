package com.smsagent.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * Lightweight native Canvas smooth wave area chart (zero third-party dependencies).
 * Animates a left-to-right clip reveal on entry and adapts gracefully to empty data.
 */
class SparklineAreaView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var dataPoints: List<Float> = listOf(0.1f, 0.25f, 0.18f, 0.42f, 0.35f, 0.58f, 0.48f, 0.72f)
    private var hasRealData: Boolean = false
    private var revealProgress: Float = 1f
    private var revealAnimator: ValueAnimator? = null

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#60A5FA")
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#5560A5FA")
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#1A8E9DB5")
    }

    private val dotHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#4460A5FA")
    }

    private val dotCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#E0F2FE")
    }

    private val linePath = Path()
    private val fillPath = Path()
    private val computedPoints = mutableListOf<PointF>()

    init {
        val density = resources.displayMetrics.density
        strokePaint.strokeWidth = 2.2f * density
        glowPaint.strokeWidth = 7f * density
        baselinePaint.strokeWidth = 0.8f * density
    }

    fun setData(values: List<Int>, animate: Boolean = true) {
        val maxVal = values.maxOrNull() ?: 0
        hasRealData = maxVal > 0
        dataPoints = if (values.size >= 2 && maxVal > 0) {
            values.map { it.toFloat() / maxVal.toFloat() }
        } else {
            // Subtle calm baseline wave when no forwards recorded yet
            listOf(0.08f, 0.14f, 0.10f, 0.16f, 0.12f, 0.18f, 0.14f, 0.16f)
        }
        if (animate) {
            animateIn()
        } else {
            revealProgress = 1f
            invalidate()
        }
    }

    fun animateIn() {
        revealAnimator?.cancel()
        if (!MotionUtils.isAnimationEnabled()) {
            revealProgress = 1f
            invalidate()
            return
        }
        revealProgress = 0f
        revealAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 680L
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener { anim ->
                revealProgress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fillPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            h.toFloat(),
            Color.parseColor("#523B82F6"),
            Color.parseColor("#00060911"),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || dataPoints.size < 2) return

        val density = resources.displayMetrics.density
        val padTop = 10f * density
        val padBottom = 6f * density
        val padEnd = 6f * density
        val usableW = w - padEnd
        val usableH = h - padTop - padBottom

        // Subtle horizontal reference grid
        canvas.drawLine(0f, padTop + usableH * 0.5f, w, padTop + usableH * 0.5f, baselinePaint)
        canvas.drawLine(0f, h - padBottom, w, h - padBottom, baselinePaint)

        computedPoints.clear()
        val step = usableW / (dataPoints.size - 1)
        for (i in dataPoints.indices) {
            val x = step * i
            val norm = dataPoints[i].coerceIn(0f, 1f)
            val y = padTop + usableH * (1f - norm)
            computedPoints.add(PointF(x, y))
        }

        linePath.reset()
        fillPath.reset()

        val first = computedPoints.first()
        linePath.moveTo(first.x, first.y)
        fillPath.moveTo(first.x, h - padBottom)
        fillPath.lineTo(first.x, first.y)

        for (i in 0 until computedPoints.size - 1) {
            val p0 = computedPoints[i]
            val p1 = computedPoints[i + 1]
            val cx = (p0.x + p1.x) * 0.5f
            linePath.cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
            fillPath.cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
        }

        val last = computedPoints.last()
        fillPath.lineTo(last.x, h - padBottom)
        fillPath.close()

        val saveCount = canvas.save()
        canvas.clipRect(0f, 0f, w * revealProgress.coerceIn(0f, 1f), h)

        val alphaScale = if (hasRealData) 1f else 0.45f
        glowPaint.alpha = (85 * alphaScale).toInt()
        strokePaint.alpha = (255 * alphaScale).toInt()
        fillPaint.alpha = (255 * alphaScale).toInt()

        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(linePath, glowPaint)
        canvas.drawPath(linePath, strokePaint)

        canvas.restoreToCount(saveCount)

        if (revealProgress > 0.92f) {
            val dotAlpha = ((revealProgress - 0.92f) / 0.08f).coerceIn(0f, 1f)
            dotHaloPaint.alpha = (95 * dotAlpha * alphaScale).toInt()
            dotCorePaint.alpha = (255 * dotAlpha).toInt()
            canvas.drawCircle(last.x, last.y, 7f * density, dotHaloPaint)
            canvas.drawCircle(last.x, last.y, 3f * density, dotCorePaint)
        }
    }

    override fun onDetachedFromWindow() {
        revealAnimator?.cancel()
        revealAnimator = null
        super.onDetachedFromWindow()
    }
}
