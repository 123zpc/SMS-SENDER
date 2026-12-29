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
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import com.smsagent.R

/**
 * Light-canvas smooth blue/indigo area chart (zero third-party dependencies).
 * Hides the fake empty baseline wave when no forwards exist yet; shows a clean subtle dot/axis instead.
 */
class SparklineAreaView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var dataPoints: List<Float> = emptyList()
    private var hasRealData: Boolean = false
    private var revealProgress: Float = 1f
    private var revealAnimator: ValueAnimator? = null

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = ContextCompat.getColor(context, R.color.chart_baseline)
    }

    private val dotHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#2A2563EB")
    }

    private val dotCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#2563EB")
    }

    private val emptyLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#382563EB")
    }

    private val emptyHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.aurora_text_secondary)
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
        alpha = 210
    }

    private val linePath = Path()
    private val fillPath = Path()
    private val computedPoints = mutableListOf<PointF>()

    init {
        val density = resources.displayMetrics.density
        strokePaint.strokeWidth = 2.2f * density
        baselinePaint.strokeWidth = 0.8f * density
        emptyLinePaint.strokeWidth = 1.4f * density
        emptyHintPaint.textSize = 11f * density
    }

    fun setData(values: List<Int>, animate: Boolean = true) {
        val maxVal = values.maxOrNull() ?: 0
        hasRealData = values.size >= 2 && maxVal > 0
        dataPoints = if (hasRealData) {
            values.map { it.toFloat() / maxVal.toFloat() }
        } else {
            emptyList()
        }
        if (hasRealData && animate) {
            animateIn()
        } else {
            revealProgress = 1f
            invalidate()
        }
    }

    fun animateIn() {
        if (!hasRealData) {
            revealProgress = 1f
            invalidate()
            return
        }
        revealAnimator?.cancel()
        if (!MotionUtils.isAnimationEnabled()) {
            revealProgress = 1f
            invalidate()
            return
        }
        revealProgress = 0f
        revealAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 640L
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener { anim ->
                revealProgress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = if (suggestedMinimumHeight > 0) {
            suggestedMinimumHeight
        } else {
            (56f * resources.displayMetrics.density).toInt()
        }
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        strokePaint.shader = LinearGradient(
            0f,
            0f,
            w.toFloat().coerceAtLeast(1f),
            0f,
            Color.parseColor("#2563EB"),
            Color.parseColor("#6366F1"),
            Shader.TileMode.CLAMP,
        )
        fillPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            h.toFloat().coerceAtLeast(1f),
            Color.parseColor("#332563EB"),
            Color.parseColor("#00FFFFFF"),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val density = resources.displayMetrics.density
        val padTop = 8f * density
        val padBottom = 6f * density
        val padEnd = 6f * density
        val usableW = w - padEnd
        val usableH = h - padTop - padBottom

        // 三条极淡参考线 + 无数据时的水平基线与居中提示，避免自适应拉高后显得像一块空白。
        canvas.drawLine(0f, padTop, w, padTop, baselinePaint)
        canvas.drawLine(0f, padTop + usableH * 0.5f, w, padTop + usableH * 0.5f, baselinePaint)
        canvas.drawLine(0f, h - padBottom, w, h - padBottom, baselinePaint)
        if (!hasRealData || dataPoints.size < 2) {
            val baseY = h - padBottom
            canvas.drawLine(0f, baseY, w, baseY, emptyLinePaint)
            canvas.drawText(
                "暂无 24H 转发数据",
                w * 0.5f,
                padTop + usableH * 0.5f - 6f * density,
                emptyHintPaint,
            )
            return
        }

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
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(linePath, strokePaint)
        canvas.restoreToCount(saveCount)

        if (revealProgress > 0.92f) {
            val dotAlpha = ((revealProgress - 0.92f) / 0.08f).coerceIn(0f, 1f)
            dotHaloPaint.alpha = (80 * dotAlpha).toInt()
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
