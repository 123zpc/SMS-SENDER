package com.smsagent.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Interactive Google Antigravity-inspired particle field on a light canvas (zero per-frame alloc).
 * - 160 particles mixing small dots and short rounded capsules rotated along drift/velocity angle.
 * - Soft cool palette (#3B82F6, #6366F1, #0EA5E9, #8B5CF6, #60A5FA) with depth sizing & alpha.
 * - Concentrated around the airy top hero & open canvas margins; attenuated behind dense inputs.
 * - Smooth ~140dp pointer repulsion with damped spring return, tap shockwave ripples,
 *   and lightweight accelerometer parallax registered only while resumed.
 */
class AntigravityParticleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr), SensorEventListener {

    private class Particle(
        var xNorm: Float,
        var yNorm: Float,
        val depth: Float, // 0.35 (far) .. 1.0 (near)
        val isCapsule: Boolean,
        val radiusPx: Float,
        val capsuleLenPx: Float,
        val baseAngleDeg: Float,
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

    private class Ripple(
        var active: Boolean = false,
        var cx: Float = 0f,
        var cy: Float = 0f,
        var radius: Float = 0f,
        var maxRadius: Float = 0f,
        var alpha: Float = 0f,
    )

    private val density = resources.displayMetrics.density
    private val repulsionRadiusPx = 140f * density
    private val repulsionStrength = 620f * density
    private val springK = 15f
    private val damping = 0.85f
    private val parallaxMaxPx = 22f * density

    private val palette = intArrayOf(
        Color.parseColor("#3B82F6"), // blue
        Color.parseColor("#6366F1"), // indigo
        Color.parseColor("#0EA5E9"), // sky
        Color.parseColor("#8B5CF6"), // violet
        Color.parseColor("#60A5FA"), // soft blue
    )

    // 少量暖色点缀，和原版 antigravity.google 主视觉的三色（蓝/红/黄）呼应。
    private val accentPalette = intArrayOf(
        Color.parseColor("#EF4444"), // red
        Color.parseColor("#F59E0B"), // amber
    )

    private val particles: Array<Particle> = Array(PARTICLE_COUNT) { idx ->
        val rng = Random(202612 + idx * 37)
        val depth = 0.35f + rng.nextFloat() * 0.65f
        val isCapsule = rng.nextFloat() < 0.38f

        // Favor airy top hero (y: 0.0–0.36) and lower/edge gaps; lighter in middle card band
        val yBucket = rng.nextFloat()
        val initialY = when {
            yBucket < 0.46f -> rng.nextFloat() * 0.34f
            yBucket < 0.72f -> 0.34f + rng.nextFloat() * 0.40f
            else -> 0.74f + rng.nextFloat() * 0.24f
        }
        val radiusDp = (1.8f + rng.nextFloat() * 2.4f) * (0.6f + 0.55f * depth)
        val capsuleLenDp = radiusDp * (3.2f + rng.nextFloat() * 2.2f)

        Particle(
            xNorm = rng.nextFloat(),
            yNorm = initialY.coerceIn(0f, 1f),
            depth = depth,
            isCapsule = isCapsule,
            radiusPx = radiusDp * density,
            capsuleLenPx = capsuleLenDp * density,
            baseAngleDeg = -90f + (rng.nextFloat() - 0.5f) * 70f,
            speedNormPerSec = (0.010f + rng.nextFloat() * 0.018f) * (0.55f + 0.6f * depth),
            swayAmpPx = (5f + rng.nextFloat() * 12f) * density * depth,
            swayFreq = 0.42f + rng.nextFloat() * 0.65f,
            phase = rng.nextFloat() * (2.0 * PI).toFloat(),
            baseAlpha = 0.45f + (0.45f * depth * (0.7f + 0.3f * rng.nextFloat())), // 0.45 – 0.9
            color = if (rng.nextFloat() < 0.15f) {
                accentPalette[rng.nextInt(accentPalette.size)]
            } else {
                palette[idx % palette.size]
            },
        )
    }

    private val ripples: Array<Ripple> = Array(MAX_RIPPLES) { Ripple() }
    private var rippleCursor = 0

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    // 柔光晕：每个粒子先画一圈低透明度的大光晕，白底上也能看出来，接近原版的发光感。
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = Color.parseColor("#3B82F6")
    }
    private val capsuleRect = RectF()

    private var elapsedSec: Float = 0f
    private var lastFrameNanos: Long = 0L
    private var tickAnimator: ValueAnimator? = null
    private var hostActive: Boolean = false

    private var pointerActive: Boolean = false
    private var pointerX: Float = 0f
    private var pointerY: Float = 0f

    // Accelerometer parallax (low-pass filtered)
    private var sensorManager: SensorManager? = null
    private var accelerometer: Sensor? = null
    private var sensorRegistered = false
    private var tiltTargetX = 0f
    private var tiltTargetY = 0f
    private var tiltX = 0f
    private var tiltY = 0f

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    }

    fun startMotion() {
        hostActive = true
        if (!MotionUtils.isAnimationEnabled()) {
            pauseAnimatorAndSensor()
            return
        }
        if (windowVisibility != VISIBLE) return

        registerSensorIfNeeded()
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
        pauseAnimatorAndSensor()
    }

    fun onPointerMove(x: Float, y: Float) {
        pointerActive = true
        pointerX = x
        pointerY = y
    }

    fun onPointerUp() {
        pointerActive = false
    }

    /**
     * Spawns a gentle expanding shockwave ring at the tapped coordinates.
     */
    fun onTap(x: Float, y: Float) {
        if (!MotionUtils.isAnimationEnabled()) return
        val r = ripples[rippleCursor]
        rippleCursor = (rippleCursor + 1) % MAX_RIPPLES
        r.active = true
        r.cx = x
        r.cy = y
        r.radius = 6f * density
        r.maxRadius = 185f * density
        r.alpha = 0.42f

        // Instant radial push pulse for crisp tactile responsiveness
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pulseRadius = 165f * density
        for (i in particles.indices) {
            val p = particles[i]
            val sway = sin((elapsedSec * p.swayFreq + p.phase).toDouble()).toFloat() * p.swayAmpPx
            val px = p.xNorm * w + sway + p.offsetX + tiltX * parallaxMaxPx * p.depth
            val py = p.yNorm * h + p.offsetY + tiltY * parallaxMaxPx * p.depth
            val dx = px - x
            val dy = py - y
            val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (dist > 0.5f && dist < pulseRadius) {
                val falloff = 1f - dist / pulseRadius
                val impulse = falloff * 240f * density * (0.6f + 0.4f * p.depth)
                p.velX += (dx / dist) * impulse
                p.velY += (dy / dist) * impulse
            }
        }
    }

    private fun registerSensorIfNeeded() {
        if (!sensorRegistered && accelerometer != null) {
            sensorRegistered = runCatching {
                sensorManager?.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI) == true
            }.getOrDefault(false)
        }
    }

    private fun unregisterSensor() {
        if (sensorRegistered) {
            runCatching { sensorManager?.unregisterListener(this) }
            sensorRegistered = false
        }
    }

    private fun pauseAnimatorAndSensor() {
        lastFrameNanos = 0L
        unregisterSensor()
        tickAnimator?.let { anim ->
            if (anim.isRunning && !anim.isPaused) {
                anim.pause()
            }
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        // Normalize gravity components to [-1, 1] for subtle depth parallax
        tiltTargetX = (-event.values[0] / 9.81f).coerceIn(-1f, 1f)
        tiltTargetY = ((event.values[1] - 4.5f) / 9.81f).coerceIn(-1f, 1f)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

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

        // Smoothly low-pass tilt
        val tiltLerp = (dt * 6f).coerceIn(0f, 1f)
        tiltX += (tiltTargetX - tiltX) * tiltLerp
        tiltY += (tiltTargetY - tiltY) * tiltLerp

        // Advance expanding shockwave ripples
        for (i in ripples.indices) {
            val r = ripples[i]
            if (!r.active) continue
            r.radius += (340f * density) * dt
            val progress = (r.radius / r.maxRadius).coerceIn(0f, 1f)
            r.alpha = 0.42f * (1f - progress) * (1f - progress)
            if (r.radius >= r.maxRadius) {
                r.active = false
            }
        }

        for (i in particles.indices) {
            val p = particles[i]

            // Antigravity upward drift
            p.yNorm -= p.speedNormPerSec * dt
            if (p.yNorm < -0.05f) {
                p.yNorm = 1.05f
                p.offsetX = 0f
                p.offsetY = 0f
                p.velX = 0f
                p.velY = 0f
            }

            val sway = sin((elapsedSec * p.swayFreq + p.phase).toDouble()).toFloat() * p.swayAmpPx
            val baseX = p.xNorm * w + sway + tiltX * parallaxMaxPx * p.depth
            val baseY = p.yNorm * h + tiltY * parallaxMaxPx * p.depth

            // Smooth ~140dp pointer repulsion field
            if (pointerActive) {
                val curX = baseX + p.offsetX
                val curY = baseY + p.offsetY
                val dx = curX - pointerX
                val dy = curY - pointerY
                val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (dist > 0.5f && dist < repulsionRadiusPx) {
                    val falloff = 1f - dist / repulsionRadiusPx
                    val force = falloff * falloff * repulsionStrength * (0.65f + 0.35f * p.depth) * dt
                    p.velX += (dx / dist) * force
                    p.velY += (dy / dist) * force
                }
            }

            // Damped spring back toward drift origin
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

        // Expanding tap shockwave ripples
        for (i in ripples.indices) {
            val r = ripples[i]
            if (!r.active) continue
            val a = (255f * r.alpha).toInt().coerceIn(0, 255)
            if (a > 2) {
                ripplePaint.alpha = a
                canvas.drawCircle(r.cx, r.cy, r.radius, ripplePaint)
            }
        }

        for (i in particles.indices) {
            val p = particles[i]
            val sway = sin((elapsedSec * p.swayFreq + p.phase).toDouble()).toFloat() * p.swayAmpPx
            val drawX = p.xNorm * w + sway + p.offsetX + tiltX * parallaxMaxPx * p.depth
            val drawY = p.yNorm * h + p.offsetY + tiltY * parallaxMaxPx * p.depth

            val edgeFade = when {
                p.yNorm < 0.08f -> (p.yNorm / 0.08f).coerceIn(0f, 1f)
                p.yNorm > 0.90f -> ((1f - p.yNorm) / 0.10f).coerceIn(0f, 1f)
                else -> 1f
            }

            // 中间卡片带里的粒子只轻微压暗，不再压到一半，否则白底上直接看不见。
            val centerDistX = kotlin.math.abs(p.xNorm - 0.5f) // 0 center .. 0.5 edge
            val inDenseBand = p.yNorm in 0.36f..0.78f && centerDistX < 0.38f
            val readabilityFactor = if (inDenseBand) 0.8f else 1f

            val shimmer = 0.86f + 0.14f * sin((elapsedSec * 1.35f + p.phase * 1.6f).toDouble()).toFloat()
            val alphaInt = (255f * p.baseAlpha * edgeFade * readabilityFactor * shimmer).toInt().coerceIn(0, 255)
            if (alphaInt <= 3) continue

            // 先画光晕，再画实心，粒子在白底和深色底上都有体积感。
            haloPaint.color = p.color
            haloPaint.alpha = (alphaInt * 0.28f).toInt().coerceIn(0, 255)
            if (p.isCapsule) {
                val speedMag = hypot(p.velX.toDouble(), p.velY.toDouble()).toFloat()
                val angleDeg = if (speedMag > 18f) {
                    Math.toDegrees(atan2(p.velY.toDouble(), p.velX.toDouble())).toFloat()
                } else {
                    p.baseAngleDeg + sin((elapsedSec * 0.6f + p.phase).toDouble()).toFloat() * 14f
                }
                val halfLen = p.capsuleLenPx * 0.5f
                val halfThick = p.radiusPx * 0.62f
                val save = canvas.save()
                canvas.translate(drawX, drawY)
                canvas.rotate(angleDeg)
                capsuleRect.set(-halfLen * 1.6f, -halfThick * 2.6f, halfLen * 1.6f, halfThick * 2.6f)
                canvas.drawRoundRect(capsuleRect, halfThick * 2.6f, halfThick * 2.6f, haloPaint)
                canvas.restoreToCount(save)
            } else {
                canvas.drawCircle(drawX, drawY, p.radiusPx * 2.6f, haloPaint)
            }

            fillPaint.color = p.color
            fillPaint.alpha = alphaInt

            if (p.isCapsule) {
                val speedMag = hypot(p.velX.toDouble(), p.velY.toDouble()).toFloat()
                val angleDeg = if (speedMag > 18f) {
                    Math.toDegrees(atan2(p.velY.toDouble(), p.velX.toDouble())).toFloat()
                } else {
                    p.baseAngleDeg + sin((elapsedSec * 0.6f + p.phase).toDouble()).toFloat() * 14f
                }
                val halfLen = p.capsuleLenPx * 0.5f
                val halfThick = p.radiusPx * 0.62f
                val save = canvas.save()
                canvas.translate(drawX, drawY)
                canvas.rotate(angleDeg)
                capsuleRect.set(-halfLen, -halfThick, halfLen, halfThick)
                canvas.drawRoundRect(capsuleRect, halfThick, halfThick, fillPaint)
                canvas.restoreToCount(save)
            } else {
                canvas.drawCircle(drawX, drawY, p.radiusPx, fillPaint)
            }
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && hostActive) {
            startMotion()
        } else {
            pauseAnimatorAndSensor()
        }
    }

    override fun onDetachedFromWindow() {
        tickAnimator?.cancel()
        tickAnimator = null
        unregisterSensor()
        pointerActive = false
        super.onDetachedFromWindow()
    }

    private companion object {
        private const val PARTICLE_COUNT = 160
        private const val MAX_RIPPLES = 3
    }
}
