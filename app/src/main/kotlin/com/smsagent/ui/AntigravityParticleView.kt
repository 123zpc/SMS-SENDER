package com.smsagent.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * Crisp minimalist ambient particle field (zero per-frame alloc).
 * - 36 subtle micro-particles: 26 crisp pinpoint dots (0.9–1.9dp) + 10 delicate starlight glints
 *   (1.3–2.2dp) with ultra-fine 4-point cross sparkles and gentle velocity-aligned tails.
 * - Zero tap ripple rings, zero large bokeh blobs, zero hazy halos on light mode; only a tight
 *   1.6x micro-glint on starlight sparks in dark mode.
 * - Smooth flow-field drift, mid-screen readability attenuation, gentle pointer/tap breeze
 *   repulsion, and low-pass accelerometer parallax registered only while resumed.
 */
class AntigravityParticleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr), SensorEventListener {

    private class Particle(
        val isStar: Boolean,
        var xNorm: Float,
        var yNorm: Float,
        val depth: Float,
        val radiusPx: Float,
        val speedNormPerSec: Float,
        val swayAmpPx: Float,
        val phase: Float,
        val baseAlpha: Float,
        val colorIndex: Int,
        val color: Int,
        val glintColor: Int,
        var offsetX: Float = 0f,
        var offsetY: Float = 0f,
        var velX: Float = 0f,
        var velY: Float = 0f,
        var glowBoost: Float = 0f,
    )

    private val density = resources.displayMetrics.density
    private val isNightMode: Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private val repulsionRadiusPx = 128f * density
    private val repulsionStrength = 420f * density
    private val springK = 14f
    private val damping = 0.86f
    private val parallaxMaxPx = 14f * density

    private val palette = if (isNightMode) {
        intArrayOf(
            Color.parseColor("#93C5FD"), // crisp ice blue
            Color.parseColor("#CBD5E1"), // silver starlight
            Color.parseColor("#A5B4FC"), // pale indigo
            Color.parseColor("#E4E4E7"), // pure neutral glint
        )
    } else {
        intArrayOf(
            Color.parseColor("#3B82F6"), // crisp blue
            Color.parseColor("#6366F1"), // subtle indigo
            Color.parseColor("#0EA5E9"), // clear sky
            Color.parseColor("#60A5FA"), // glacier blue
        )
    }

    // Tight micro-glint shaders used exclusively on starlight specks in dark mode
    private val darkGlintShaders: Array<RadialGradient> = Array(palette.size) { i ->
        val c = palette[i]
        RadialGradient(
            0f,
            0f,
            1f,
            intArrayOf(withAlpha(c, 180), withAlpha(c, 0)),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    private val shaderMatrix = Matrix()

    private val particles: Array<Particle> = Array(PARTICLE_COUNT) { idx ->
        val rng = Random(202612 + idx * 59)
        val isStar = idx >= DOT_COUNT

        val depth: Float
        val radiusDp: Float
        val speedNorm: Float
        val baseAlpha: Float
        val swayDp: Float

        if (!isStar) {
            depth = 0.35f + rng.nextFloat() * 0.45f
            radiusDp = 0.9f + rng.nextFloat() * 1.0f
            speedNorm = 0.007f + rng.nextFloat() * 0.011f
            baseAlpha = if (isNightMode) {
                0.24f + rng.nextFloat() * 0.24f
            } else {
                0.13f + rng.nextFloat() * 0.14f
            }
            swayDp = (4f + rng.nextFloat() * 8f) * depth
        } else {
            depth = 0.72f + rng.nextFloat() * 0.28f
            radiusDp = 1.3f + rng.nextFloat() * 0.9f
            speedNorm = 0.010f + rng.nextFloat() * 0.013f
            baseAlpha = if (isNightMode) {
                0.38f + rng.nextFloat() * 0.28f
            } else {
                0.18f + rng.nextFloat() * 0.16f
            }
            swayDp = (5f + rng.nextFloat() * 10f) * depth
        }

        val bucket = rng.nextFloat()
        val initialY = when {
            bucket < 0.44f -> 0.02f + rng.nextFloat() * 0.30f
            bucket < 0.68f -> 0.32f + rng.nextFloat() * 0.44f
            else -> 0.76f + rng.nextFloat() * 0.22f
        }

        val colorIndex = idx % palette.size
        val color = palette[colorIndex]
        Particle(
            isStar = isStar,
            xNorm = rng.nextFloat(),
            yNorm = initialY.coerceIn(0f, 1f),
            depth = depth,
            radiusPx = radiusDp * density,
            speedNormPerSec = speedNorm,
            swayAmpPx = swayDp * density,
            phase = rng.nextFloat() * (2.0 * PI).toFloat(),
            baseAlpha = baseAlpha,
            colorIndex = colorIndex,
            color = color,
            glintColor = blendTowardWhite(color, if (isNightMode) 0.78f else 0.55f),
        )
    }

    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fineLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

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
     * Applies a gentle outward breeze impulse to nearby specks without drawing any ripple ring.
     */
    fun onTap(x: Float, y: Float) {
        if (!MotionUtils.isAnimationEnabled()) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pulseRadius = 140f * density
        for (i in particles.indices) {
            val p = particles[i]
            val sway = computeFlowSway(p)
            val px = p.xNorm * w + sway + p.offsetX + tiltX * parallaxMaxPx * p.depth
            val py = p.yNorm * h + p.offsetY + tiltY * parallaxMaxPx * p.depth
            val dx = px - x
            val dy = py - y
            val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (dist > 0.5f && dist < pulseRadius) {
                val falloff = 1f - dist / pulseRadius
                val impulse = falloff * 170f * density * (0.6f + 0.4f * p.depth)
                p.velX += (dx / dist) * impulse
                p.velY += (dy / dist) * impulse
                p.glowBoost = max(p.glowBoost, falloff * 0.8f)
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
        tiltTargetX = (-event.values[0] / 9.81f).coerceIn(-1f, 1f)
        tiltTargetY = ((event.values[1] - 4.5f) / 9.81f).coerceIn(-1f, 1f)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun computeFlowSway(p: Particle): Float =
        sin((p.yNorm * 3.1f + elapsedSec * 0.34f + p.phase * 0.35f).toDouble()).toFloat() * p.swayAmpPx

    private fun smoothstep01(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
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

        val tiltLerp = (dt * 6f).coerceIn(0f, 1f)
        tiltX += (tiltTargetX - tiltX) * tiltLerp
        tiltY += (tiltTargetY - tiltY) * tiltLerp

        for (i in particles.indices) {
            val p = particles[i]

            p.glowBoost = (p.glowBoost - dt * 2.4f).coerceAtLeast(0f)

            p.yNorm -= p.speedNormPerSec * dt
            if (p.yNorm < -0.05f) {
                p.yNorm = 1.05f
                p.offsetX = 0f
                p.offsetY = 0f
                p.velX = 0f
                p.velY = 0f
                p.glowBoost = 0f
            }

            val sway = computeFlowSway(p)
            val baseX = p.xNorm * w + sway + tiltX * parallaxMaxPx * p.depth
            val baseY = p.yNorm * h + tiltY * parallaxMaxPx * p.depth

            if (pointerActive) {
                val curX = baseX + p.offsetX
                val curY = baseY + p.offsetY
                val dx = curX - pointerX
                val dy = curY - pointerY
                val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (dist > 0.5f && dist < repulsionRadiusPx) {
                    val falloff = 1f - dist / repulsionRadiusPx
                    val force = falloff * falloff * repulsionStrength * (0.6f + 0.4f * p.depth) * dt
                    p.velX += (dx / dist) * force
                    p.velY += (dy / dist) * force
                    p.glowBoost = max(p.glowBoost, falloff * 0.7f)
                }
            }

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

        val minTailPx = 3f * density
        val maxTailPx = 11f * density
        val tailSpeedRef = 190f * density
        val sparkStrokePx = (0.85f * density).coerceAtLeast(1f)

        for (i in particles.indices) {
            val p = particles[i]
            val sway = computeFlowSway(p)
            val drawX = p.xNorm * w + sway + p.offsetX + tiltX * parallaxMaxPx * p.depth
            val drawY = p.yNorm * h + p.offsetY + tiltY * parallaxMaxPx * p.depth

            val edgeFade = when {
                p.yNorm < 0.08f -> smoothstep01(p.yNorm / 0.08f)
                p.yNorm > 0.90f -> smoothstep01((1f - p.yNorm) / 0.10f)
                else -> 1f
            }

            // Soft readability attenuation behind mid-screen cards
            val yMask = 1f - smoothstep01(abs(p.yNorm - 0.56f) / 0.25f)
            val xMask = 1f - smoothstep01(abs(p.xNorm - 0.50f) / 0.44f)
            val readabilityFactor = 1f - 0.62f * yMask * xMask

            val shimmer = 0.84f + 0.16f * sin((elapsedSec * 1.4f + p.phase * 1.5f).toDouble()).toFloat()
            val effectiveAlpha =
                ((p.baseAlpha + 0.28f * p.glowBoost) * edgeFade * readabilityFactor * shimmer)
                    .coerceIn(0f, 1f)
            val alphaInt = (255f * effectiveAlpha).toInt()
            if (alphaInt <= 2) continue

            if (!p.isStar) {
                corePaint.color = p.color
                corePaint.alpha = alphaInt
                canvas.drawCircle(drawX, drawY, p.radiusPx, corePaint)
            } else {
                val driftVy = -p.speedNormPerSec * h
                val tvx = p.velX
                val tvy = p.velY + driftVy
                val speedMag = hypot(tvx.toDouble(), tvy.toDouble()).toFloat()
                val tailAlpha = (alphaInt * 0.28f).toInt()
                if (tailAlpha > 2) {
                    val ux: Float
                    val uy: Float
                    if (speedMag > 0.5f) {
                        ux = tvx / speedMag
                        uy = tvy / speedMag
                    } else {
                        ux = 0f
                        uy = -1f
                    }
                    val tailLen = (minTailPx + (speedMag / tailSpeedRef) * (maxTailPx - minTailPx))
                        .coerceIn(minTailPx, maxTailPx)
                    fineLinePaint.color = p.color
                    fineLinePaint.strokeWidth = sparkStrokePx
                    fineLinePaint.alpha = tailAlpha
                    canvas.drawLine(
                        drawX - ux * tailLen,
                        drawY - uy * tailLen,
                        drawX,
                        drawY,
                        fineLinePaint,
                    )
                }

                // Tight micro-glint only in dark mode so light canvas stays completely crisp
                if (isNightMode) {
                    val glintRadius = p.radiusPx * 1.6f
                    val shader = darkGlintShaders[p.colorIndex]
                    shaderMatrix.reset()
                    shaderMatrix.setScale(glintRadius, glintRadius)
                    shaderMatrix.postTranslate(drawX, drawY)
                    shader.setLocalMatrix(shaderMatrix)
                    glintPaint.shader = shader
                    glintPaint.alpha = (alphaInt * 0.55f).toInt()
                    canvas.drawCircle(drawX, drawY, glintRadius, glintPaint)
                }

                // Crisp 4-point cross sparkle
                val arm = p.radiusPx * (1.8f + 0.4f * shimmer)
                fineLinePaint.color = p.glintColor
                fineLinePaint.strokeWidth = sparkStrokePx
                fineLinePaint.alpha = (alphaInt * 0.85f).toInt()
                canvas.drawLine(drawX - arm, drawY, drawX + arm, drawY, fineLinePaint)
                canvas.drawLine(drawX, drawY - arm, drawX, drawY + arm, fineLinePaint)

                corePaint.color = p.color
                corePaint.alpha = alphaInt
                canvas.drawCircle(drawX, drawY, p.radiusPx * 0.65f, corePaint)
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
        private const val DOT_COUNT = 26
        private const val STAR_COUNT = 10
        private const val PARTICLE_COUNT = DOT_COUNT + STAR_COUNT

        private fun withAlpha(color: Int, alpha: Int): Int =
            Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

        private fun blendTowardWhite(color: Int, amount: Float): Int {
            val t = amount.coerceIn(0f, 1f)
            val r = (Color.red(color) + (255 - Color.red(color)) * t).toInt().coerceIn(0, 255)
            val g = (Color.green(color) + (255 - Color.green(color)) * t).toInt().coerceIn(0, 255)
            val b = (Color.blue(color) + (255 - Color.blue(color)) * t).toInt().coerceIn(0, 255)
            return Color.rgb(r, g, b)
        }
    }
}
