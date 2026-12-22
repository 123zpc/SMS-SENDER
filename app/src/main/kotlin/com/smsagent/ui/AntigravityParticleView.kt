package com.smsagent.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Lightweight native Canvas "Antigravity Particle" ambient layer (zero per-frame allocation).
 * 42 restrained micro-particles drift gently upward with subtle sine sway and softly repel
 * from pointer contact with damped spring return. Pauses automatically in background.
 */
class AntigravityParticleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private class Particle(
        var xNorm: Float,
        var yNorm: Float,
        val radiusPx: Float,
        val speedNormPerSec: Float,
        val swayAmpPx: Float,
        val swayFreq: Float,
        val phase: Float,
        val baseAlpha: Float,
        val color: Int,
        var offsetX: Float = 0f,
        var offsetY: Float = 0f,
        var velX: Float = 0f,
        var velY: Float = 0f,
    )

    private val density = resources.displayMetrics.density
    private val repulsionRadiusPx = 112f * density
    private val repulsionStrength = 480f * density
    private val springK = 14f
    private val damping = 0.84f

    private val palette = intArrayOf(
        Color.parseColor("#60A5FA"), // ice blue
        Color.parseColor("#E2E8F0"), // mist white
        Color.parseColor("#38BDF8"), // faint cyan
    )

    private val particles: Array<Particle> = Array(PARTICLE_COUNT) { idx ->
        val rng = Random(2026 + idx * 31)
        val radiusDp = 1.2f + rng.nextFloat() * 1.6f // 1.2dp – 2.8dp
        val yBias = rng.nextFloat()
        // Concentrate slightly more in the upper-middle zone to echo the aurora horizon
        val initialY = yBias * yBias * 0.92f + 0.04f
        Particle(
            xNorm = rng.nextFloat(),
            yNorm = initialY.coerceIn(0f, 1f),
            radiusPx = radiusDp * density,
            speedNormPerSec = 0.012f + rng.nextFloat() * 0.022f,
            swayAmpPx = (5f + rng.nextFloat() * 11f) * density,
            swayFreq = 0.45f + rng.nextFloat() * 0.65f,
            phase = rng.nextFloat() * (2.0 * PI).toFloat(),
            baseAlpha = 0.15f + rng.nextFloat() * 0.40f, // 0.15 – 0.55
            color = palette[idx % palette.size],
        )
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private var elapsedSec: Float = 0f
    private var lastFrameNanos: Long = 0L
    private var tickAnimator: ValueAnimator? = null
    private var hostActive: Boolean = false

    private var pointerActive: Boolean = false
    private var pointerX: Float = 0f
    private var pointerY: Float = 0f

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

        lastFrameNanos = 0L
        val current = tickAnimator
        if (current == null) {
            tickAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1000L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { onFrameTick() }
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
        pointerActive = false
        pauseAnimatorOnly()
    }

    fun onPointerMove(x: Float, y: Float) {
        pointerActive = true
        pointerX = x
        pointerY = y
    }

    fun onPointerUp() {
        pointerActive = false
    }

    private fun pauseAnimatorOnly() {
        lastFrameNanos = 0L
        tickAnimator?.let { anim ->
            if (anim.isRunning && !anim.isPaused) {
                anim.pause()
            }
        }
    }

    private fun onFrameTick() {
        val nowNanos = System.nanoTime()
        if (lastFrameNanos == 0L) {
            lastFrameNanos = nowNanos
            return
        }
        val dt = ((nowNanos - lastFrameNanos) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
        lastFrameNanos = nowNanos
        elapsedSec += dt

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        for (i in particles.indices) {
            val p = particles[i]

            // Antigravity upward drift
            p.yNorm -= p.speedNormPerSec * dt
            if (p.yNorm < -0.04f) {
                p.yNorm = 1.04f
                p.offsetX = 0f
                p.offsetY = 0f
                p.velX = 0f
                p.velY = 0f
            }

            // Base drifted position
            val sway = sin((elapsedSec * p.swayFreq + p.phase).toDouble()).toFloat() * p.swayAmpPx
            val baseX = p.xNorm * w + sway
            val baseY = p.yNorm * h

            // Gentle pointer repulsion impulse when touching
            if (pointerActive) {
                val curX = baseX + p.offsetX
                val curY = baseY + p.offsetY
                val dx = curX - pointerX
                val dy = curY - pointerY
                val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (dist > 0.5f && dist < repulsionRadiusPx) {
                    val falloff = 1f - dist / repulsionRadiusPx
                    val force = falloff * falloff * repulsionStrength * dt
                    p.velX += (dx / dist) * force
                    p.velY += (dy / dist) * force
                }
            }

            // Damped spring back toward (0, 0) offset
            p.velX += (-p.offsetX * springK) * dt
            p.velY += (-p.offsetY * springK) * dt
            p.velX *= damping
            p.velY *= damping
            p.offsetX += p.velX * dt
            p.offsetY += p.velY * dt
        }

        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        for (i in particles.indices) {
            val p = particles[i]
            val sway = sin((elapsedSec * p.swayFreq + p.phase).toDouble()).toFloat() * p.swayAmpPx
            val drawX = p.xNorm * w + sway + p.offsetX
            val drawY = p.yNorm * h + p.offsetY

            // Smooth fade-in from bottom edge and fade-out at top edge
            val edgeFade = when {
                p.yNorm < 0.12f -> (p.yNorm / 0.12f).coerceIn(0f, 1f)
                p.yNorm > 0.85f -> ((1f - p.yNorm) / 0.15f).coerceIn(0f, 1f)
                else -> 1f
            }
            val shimmer = 0.85f + 0.15f * sin((elapsedSec * 1.4f + p.phase * 1.7f).toDouble()).toFloat()
            val alphaInt = (255f * p.baseAlpha * edgeFade * shimmer).toInt().coerceIn(0, 255)
            if (alphaInt <= 2) continue

            paint.color = p.color
            paint.alpha = alphaInt
            canvas.drawCircle(drawX, drawY, p.radiusPx, paint)
        }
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
        tickAnimator?.cancel()
        tickAnimator = null
        pointerActive = false
        super.onDetachedFromWindow()
    }

    private companion object {
        private const val PARTICLE_COUNT = 42
    }
}
