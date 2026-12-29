package com.smsagent.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Airy pure-white minimalist background in light mode (#FFFFFF -> #F6F8FC with ultra-subtle
 * edge ambient washes kept clear of top-center badges), and true OLED neutral black (#000000 ->
 * #050507, zero blue-gray wash overlay) in dark mode.
 */
class AuroraBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val basePaint = Paint(Paint.DITHER_FLAG)

    // Ultra-subtle edge washes for light mode only (never placed behind top-center version badge)
    private val wash1Shader = RadialGradient(
        0f,
        0f,
        1f,
        intArrayOf(
            Color.parseColor("#093B82F6"),
            Color.parseColor("#0460A5FA"),
            Color.TRANSPARENT,
        ),
        floatArrayOf(0f, 0.55f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val wash2Shader = RadialGradient(
        0f,
        0f,
        1f,
        intArrayOf(
            Color.parseColor("#076366F1"),
            Color.parseColor("#038B5CF6"),
            Color.TRANSPARENT,
        ),
        floatArrayOf(0f, 0.55f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val wash3Shader = RadialGradient(
        0f,
        0f,
        1f,
        intArrayOf(
            Color.parseColor("#080EA5E9"),
            Color.parseColor("#043B82F6"),
            Color.TRANSPARENT,
        ),
        floatArrayOf(0f, 0.55f, 1f),
        Shader.TileMode.CLAMP,
    )

    private val wash1Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = wash1Shader }
    private val wash2Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = wash2Shader }
    private val wash3Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = wash3Shader }
    private val matrix = Matrix()

    private var phase: Float = 0f
    private var tabShift: Float = -0.10f
    private var driftAnimator: ValueAnimator? = null
    private var tabShiftAnimator: ValueAnimator? = null
    private var hostActive: Boolean = false
    private val nightMode: Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        basePaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            h.toFloat().coerceAtLeast(1f),
            Color.parseColor(if (nightMode) "#000000" else "#FFFFFF"),
            Color.parseColor(if (nightMode) "#050507" else "#F6F8FC"),
            Shader.TileMode.CLAMP,
        )
    }

    fun startMotion() {
        hostActive = true
        if (nightMode || !MotionUtils.isAnimationEnabled()) {
            pauseAnimatorOnly()
            return
        }
        if (windowVisibility != VISIBLE) return

        val current = driftAnimator
        if (current == null) {
            driftAnimator = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
                duration = 16_000L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    phase = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else if (current.isPaused) {
            current.resume()
        } else if (!current.isRunning) {
            current.start()
        }
    }

    fun pauseMotion() {
        hostActive = false
        pauseAnimatorOnly()
    }

    private fun pauseAnimatorOnly() {
        driftAnimator?.let { anim ->
            if (anim.isRunning && !anim.isPaused) {
                anim.pause()
            }
        }
    }

    fun setTabFocus(tabIndex: Int, tabCount: Int, animate: Boolean = true) {
        if (nightMode) return
        val count = tabCount.coerceAtLeast(2)
        val normalized = (tabIndex.toFloat() / (count - 1).toFloat()) - 0.5f
        val target = normalized * 0.24f

        tabShiftAnimator?.cancel()
        if (!animate || !MotionUtils.isAnimationEnabled()) {
            tabShift = target
            invalidate()
            return
        }

        tabShiftAnimator = ValueAnimator.ofFloat(tabShift, target).apply {
            duration = 520L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                tabShift = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawRect(0f, 0f, w, h, basePaint)
        if (nightMode) return

        val p = phase.toDouble()
        val s1 = sin(p).toFloat()
        val c1 = cos(p).toFloat()
        val s2 = sin(p * 1.2 + 2.0).toFloat()
        val c2 = cos(p * 0.8 + 1.1).toFloat()

        // Keep soft edge washes away from top-center header/version pills
        drawWash(canvas, wash1Shader, wash1Paint, w * (0.04f + tabShift * 0.5f + s1 * 0.05f), h * (0.28f + c1 * 0.04f), w * 0.56f, h * 0.26f, 0.90f + 0.10f * s1)
        drawWash(canvas, wash2Shader, wash2Paint, w * (0.98f + tabShift * 0.4f - s2 * 0.05f), h * (0.42f + c2 * 0.04f), w * 0.54f, h * 0.28f, 0.88f + 0.12f * c1)
        drawWash(canvas, wash3Shader, wash3Paint, w * (0.16f + tabShift * 0.6f + c2 * 0.06f), h * (0.94f - s1 * 0.02f), w * 0.60f, h * 0.20f, 0.85f + 0.15f * s2)
    }

    private fun drawWash(
        canvas: Canvas,
        shader: RadialGradient,
        paint: Paint,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        alphaFactor: Float,
    ) {
        matrix.reset()
        matrix.setScale(rx, ry)
        matrix.postTranslate(cx, cy)
        shader.setLocalMatrix(matrix)
        paint.alpha = (255f * alphaFactor.coerceIn(0.45f, 1f)).toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && hostActive) {
            startMotion()
        } else {
            pauseAnimatorOnly()
        }
    }

    override fun onDetachedFromWindow() {
        driftAnimator?.cancel()
        tabShiftAnimator?.cancel()
        driftAnimator = null
        tabShiftAnimator = null
        super.onDetachedFromWindow()
    }
}
