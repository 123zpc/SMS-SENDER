package com.smsagent.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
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
 * Lightweight, zero-allocation-per-frame animated aurora horizon background.
 * Renders 3 ultra-soft cobalt/ice-blue radial glows drifting slowly over #060911.
 * Pauses automatically in background, when detached, or when system animations are disabled.
 */
class AuroraBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val baseColor = Color.parseColor("#060911")

    // Unit-radius radial shaders transformed via Matrix every frame (no per-frame shader allocation)
    private val orb1Shader = RadialGradient(
        0f,
        0f,
        1f,
        intArrayOf(
            Color.parseColor("#4D1E40AF"),
            Color.parseColor("#1F1E3A8A"),
            Color.TRANSPARENT,
        ),
        floatArrayOf(0f, 0.5f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val orb2Shader = RadialGradient(
        0f,
        0f,
        1f,
        intArrayOf(
            Color.parseColor("#332563EB"),
            Color.parseColor("#141D4ED8"),
            Color.TRANSPARENT,
        ),
        floatArrayOf(0f, 0.52f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val orb3Shader = RadialGradient(
        0f,
        0f,
        1f,
        intArrayOf(
            Color.parseColor("#240EA5E9"),
            Color.parseColor("#0A0284C7"),
            Color.TRANSPARENT,
        ),
        floatArrayOf(0f, 0.55f, 1f),
        Shader.TileMode.CLAMP,
    )

    private val orb1Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = orb1Shader }
    private val orb2Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = orb2Shader }
    private val orb3Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = orb3Shader }
    private val matrix = Matrix()

    private var phase: Float = 0f
    private var tabShift: Float = -0.14f
    private var driftAnimator: ValueAnimator? = null
    private var tabShiftAnimator: ValueAnimator? = null
    private var hostActive: Boolean = false

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun startMotion() {
        hostActive = true
        if (!MotionUtils.isAnimationEnabled()) {
            pauseAnimatorOnly()
            return
        }
        if (windowVisibility != VISIBLE) return

        val current = driftAnimator
        if (current == null) {
            driftAnimator = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
                duration = 14_000L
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

    /**
     * Gently shifts the aurora focus horizontally to follow the selected tab index.
     */
    fun setTabFocus(tabIndex: Int, tabCount: Int, animate: Boolean = true) {
        val count = tabCount.coerceAtLeast(2)
        val normalized = (tabIndex.toFloat() / (count - 1).toFloat()) - 0.5f // [-0.5, 0.5]
        val target = normalized * 0.36f // restrained horizontal shift [-0.18, +0.18]

        tabShiftAnimator?.cancel()
        if (!animate || !MotionUtils.isAnimationEnabled()) {
            tabShift = target
            invalidate()
            return
        }

        tabShiftAnimator = ValueAnimator.ofFloat(tabShift, target).apply {
            duration = 560L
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

        canvas.drawColor(baseColor)

        val p = phase.toDouble()
        val s1 = sin(p).toFloat()
        val c1 = cos(p).toFloat()
        val s2 = sin(p * 1.3 + 2.1).toFloat()
        val c2 = cos(p * 0.9 + 1.4).toFloat()

        // Orb 1: primary cobalt horizon glow
        val cx1 = w * (0.42f + tabShift + s1 * 0.14f)
        val cy1 = h * (0.04f + c1 * 0.035f)
        val rx1 = w * (0.88f + s2 * 0.08f)
        val ry1 = h * (0.34f + c2 * 0.035f)
        drawOrb(canvas, orb1Shader, orb1Paint, cx1, cy1, rx1, ry1, 0.85f + 0.15f * s1)

        // Orb 2: secondary royal blue counter-drifting glow
        val cx2 = w * (0.72f + tabShift * 0.7f - s2 * 0.16f)
        val cy2 = h * (0.10f + sin(p + 1.7).toFloat() * 0.045f)
        val rx2 = w * (0.72f + c1 * 0.07f)
        val ry2 = h * (0.28f + s1 * 0.03f)
        drawOrb(canvas, orb2Shader, orb2Paint, cx2, cy2, rx2, ry2, 0.82f + 0.18f * c1)

        // Orb 3: subtle ice-cyan sheen
        val cx3 = w * (0.22f + tabShift * 1.1f + c2 * 0.12f)
        val cy3 = h * (0.02f + sin(p * 0.8 + 3.4).toFloat() * 0.03f)
        val rx3 = w * (0.64f - s1 * 0.06f)
        val ry3 = h * (0.24f + c2 * 0.025f)
        drawOrb(canvas, orb3Shader, orb3Paint, cx3, cy3, rx3, ry3, 0.78f + 0.22f * s2)
    }

    private fun drawOrb(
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
        paint.alpha = (255f * alphaFactor.coerceIn(0.4f, 1f)).toInt()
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
