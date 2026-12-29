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
 * Refined Apple/VisionOS-inspired luminous aurora particle field (zero per-frame alloc).
 * - 48 curated depth particles across 3 tiers: soft radial bokeh orbs, glowing micro-motes,
 *   and foreground starlight sparks with delicate velocity-aligned trails.
 * - Theme-aware pastel palette on light canvas and luminous midnight starlight in dark mode.
 * - Cohesive flow-field drift, smooth readability attenuation behind mid-screen form cards,
 *   gentle pointer repulsion with proximity glow boost, feathered radial tap waves,
 *   and low-pass accelerometer parallax registered only while resumed.
 */
class AntigravityParticleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr), SensorEventListener {

    private class Particle(
        val kind: Int,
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

    private class TapWave(
        var active: Boolean = false,
        var cx: Float = 0f,
        var cy: Float = 0f,
        var progress: Float = 0f,
        var maxRadius: Float = 0f,
        var peakAlpha: Float = 0f,
    )

    private val density = resources.displayMetrics.density
    private val isNightMode: Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private val repulsionRadiusPx = 140f * density
    private val repulsionStrength = 480f * density
    private val springK = 14f
    private val damping = 0.86f
    private val parallaxMaxPx = 18f * density

    private val palette = if (isNightMode) {
        intArrayOf(
            Color.parseColor("#60A5FA"),
            Color.parseColor("#38BDF8"),
            Color.parseColor("#818CF8"),
            Color.parseColor("#C4B5FD"),
            Color.parseColor("#E0F2FE"),
        )
    } else {
        intArrayOf(
            Color.parseColor("#60A5FA"), // glacier blue
            Color.parseColor("#818CF8"), // soft periwinkle
            Color.parseColor("#38BDF8"), // crystal sky
            Color.parseColor("#93C5FD"), // ice mist
            Color.parseColor("#A5B4FC"), // pale lavender
        )
    }

    private val haloShaders: Array<RadialGradient> = Array(palette.size) { i ->
        val c = palette[i]
        RadialGradient(
            0f,
            0f,
            1f,
            intArrayOf(withAlpha(c, 255), withAlpha(c, 107), withAlpha(c, 0)),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    private val tapWaveColor = Color.parseColor(if (isNightMode) "#93C5FD" else "#3B82F6")
    private val tapWaveShader = RadialGradient(
        0f,
        0f,
        1f,
        intArrayOf(
            withAlpha(tapWaveColor, 0),
            withAlpha(tapWaveColor, 0),
            withAlpha(tapWaveColor, 255),
            withAlpha(tapWaveColor, 0),
        ),
        floatArrayOf(0f, 0.58f, 0.85f, 1f),
        Shader.TileMode.CLAMP,
    )

    private val shaderMatrix = Matrix()

    private val particles: Array<Particle> = Array(PARTICLE_COUNT) { idx ->
        val rng = Random(202612 + idx * 53)
        val kind = when {
            idx < BOKEH_COUNT -> KIND_BOKEH
            idx < BOKEH_COUNT + MOTE_COUNT -> KIND_MOTE
            else -> KIND_SPARK
        }

        val depth: Float
        val radiusDp: Float
        val speedNorm: Float
        val baseAlpha: Float
        val initialY: Float
        val swayDp: Float

        when (kind) {
            KIND_BOKEH -> {
                depth = 0.25f + rng.nextFloat() * 0.25f
                radiusDp = 16f + rng.nextFloat() * 16f
                speedNorm = 0.004f + rng.nextFloat() * 0.005f
                baseAlpha = if (isNightMode) {
                    0.10f + rng.nextFloat() * 0.08f
                } else {
                    0.06f + rng.nextFloat() * 0.06f
                }
                initialY = if (idx % 2 == 0) {
                    0.02f + rng.nextFloat() * 0.32f
                } else {
                    0.78f + rng.nextFloat() * 0.20f
                }
                swayDp = 6f + rng.nextFloat() * 10f
            }
            KIND_MOTE -> {
                depth = 0.45f + rng.nextFloat() * 0.40f
                radiusDp = 1.1f + rng.nextFloat() * 1.1f
                speedNorm = 0.008f + rng.nextFloat() * 0.012f
                baseAlpha = if (isNightMode) {
                    0.26f + rng.nextFloat() * 0.24f
                } else {
                    0.16f + rng.nextFloat() * 0.16f
                }
                val bucket = rng.nextFloat()
                initialY = when {
                    bucket < 0.45f -> 0.02f + rng.nextFloat() * 0.33f
                    bucket < 0.70f -> 0.35f + rng.nextFloat() * 0.41f
                    else -> 0.76f + rng.nextFloat() * 0.22f
                }
                swayDp = (5f + rng.nextFloat() * 9f) * depth
            }
            else -> {
                depth = 0.75f + rng.nextFloat() * 0.25f
                radiusDp = 1.1f + rng.nextFloat() * 0.65f
                speedNorm = 0.011f + rng.nextFloat() * 0.015f
                baseAlpha = if (isNightMode) {
                    0.32f + rng.nextFloat() * 0.26f
                } else {
                    0.20f + rng.nextFloat() * 0.18f
                }
                val bucket = rng.nextFloat()
                initialY = when {
                    bucket < 0.45f -> 0.02f + rng.nextFloat() * 0.33f
                    bucket < 0.70f -> 0.35f + rng.nextFloat() * 0.41f
                    else -> 0.76f + rng.nextFloat() * 0.22f
                }
                swayDp = (6f + rng.nextFloat() * 11f) * depth
            }
        }

        val colorIndex = idx % palette.size
        val color = palette[colorIndex]
        Particle(
            kind = kind,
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
            glintColor = blendTowardWhite(color, if (isNightMode) 0.80f else 0.68f),
        )
    }

    private val tapWaves: Array<TapWave> = Array(MAX_WAVES) { TapWave() }
    private var waveCursor = 0

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        shader = tapWaveShader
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
     * Spawns a soft feathered radial light wave and gentle outward breeze at the tap point.
     */
    fun onTap(x: Float, y: Float) {
        if (!MotionUtils.isAnimationEnabled()) return
        val wave = tapWaves[waveCursor]
        waveCursor = (waveCursor + 1) % MAX_WAVES
        wave.active = true
        wave.cx = x
        wave.cy = y
        wave.progress = 0f
        wave.maxRadius = 140f * density
        wave.peakAlpha = if (isNightMode) 0.30f else 0.22f

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pulseRadius = 155f * density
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
                val impulse = falloff * 185f * density * (0.6f + 0.4f * p.depth)
                p.velX += (dx / dist) * impulse
                p.velY += (dy / dist) * impulse
                p.glowBoost = max(p.glowBoost, falloff)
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
        sin((p.yNorm * 3.1f + elapsedSec * 0.35f + p.phase * 0.35f).toDouble()).toFloat() * p.swayAmpPx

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

        for (i in tapWaves.indices) {
            val wave = tapWaves[i]
            if (!wave.active) continue
            wave.progress += dt / WAVE_DURATION_SEC
            if (wave.progress >= 1f) {
                wave.active = false
            }
        }

        for (i in particles.indices) {
            val p = particles[i]

            p.glowBoost = (p.glowBoost - dt * 2.2f).coerceAtLeast(0f)

            p.yNorm -= p.speedNormPerSec * dt
            if (p.yNorm < -0.06f) {
                p.yNorm = 1.06f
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
                    p.glowBoost = max(p.glowBoost, falloff * 0.9f)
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

        // Soft feathered radial light waves on tap
        for (i in tapWaves.indices) {
            val wave = tapWaves[i]
            if (!wave.active) continue
            val t = wave.progress.coerceIn(0f, 1f)
            val inv = 1f - t
            val radius = wave.maxRadius * (1f - inv * inv * inv)
            val alphaInt = (255f * wave.peakAlpha * inv * inv).toInt().coerceIn(0, 255)
            if (alphaInt > 2 && radius > 1f) {
                shaderMatrix.reset()
                shaderMatrix.setScale(radius, radius)
                shaderMatrix.postTranslate(wave.cx, wave.cy)
                tapWaveShader.setLocalMatrix(shaderMatrix)
                wavePaint.alpha = alphaInt
                canvas.drawCircle(wave.cx, wave.cy, radius, wavePaint)
            }
        }

        val minTailPx = 4f * density
        val maxTailPx = 15f * density
        val tailSpeedRef = 180f * density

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

            // Smooth continuous readability attenuation behind dense mid-screen form cards
            val yMask = 1f - smoothstep01(abs(p.yNorm - 0.57f) / 0.25f)
            val xMask = 1f - smoothstep01(abs(p.xNorm - 0.50f) / 0.44f)
            val readabilityFactor = 1f - 0.58f * yMask * xMask

            val shimmer = 0.88f + 0.12f * sin((elapsedSec * 1.15f + p.phase * 1.4f).toDouble()).toFloat()
            val effectiveAlpha =
                ((p.baseAlpha + 0.35f * p.glowBoost) * edgeFade * readabilityFactor * shimmer)
                    .coerceIn(0f, 1f)
            val coreAlphaInt = (255f * effectiveAlpha).toInt()
            if (coreAlphaInt <= 2) continue

            val haloScale = 1f + 0.25f * p.glowBoost

            when (p.kind) {
                KIND_BOKEH -> {
                    val haloRadius = p.radiusPx * haloScale
                    drawHalo(canvas, drawX, drawY, haloRadius, p.colorIndex, coreAlphaInt)
                }
                KIND_MOTE -> {
                    val haloRadius = p.radiusPx * 3.6f * haloScale
                    val haloAlpha = (coreAlphaInt * 0.42f).toInt()
                    if (haloAlpha > 1) {
                        drawHalo(canvas, drawX, drawY, haloRadius, p.colorIndex, haloAlpha)
                    }
                    corePaint.color = p.color
                    corePaint.alpha = coreAlphaInt
                    canvas.drawCircle(drawX, drawY, p.radiusPx, corePaint)

                    val glintAlpha = (coreAlphaInt * 0.55f).toInt()
                    if (glintAlpha > 2) {
                        corePaint.color = p.glintColor
                        corePaint.alpha = glintAlpha
                        canvas.drawCircle(drawX, drawY, p.radiusPx * 0.45f, corePaint)
                    }
                }
                else -> {
                    val driftVy = -p.speedNormPerSec * h
                    val tvx = p.velX
                    val tvy = p.velY + driftVy
                    val speedMag = hypot(tvx.toDouble(), tvy.toDouble()).toFloat()
                    val tailAlpha = (coreAlphaInt * 0.26f).toInt()
                    if (tailAlpha > 1) {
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
                        tailPaint.color = p.color
                        tailPaint.strokeWidth = p.radiusPx * 1.1f
                        tailPaint.alpha = tailAlpha
                        canvas.drawLine(
                            drawX - ux * tailLen,
                            drawY - uy * tailLen,
                            drawX,
                            drawY,
                            tailPaint,
                        )
                    }

                    val haloRadius = p.radiusPx * 3.2f * haloScale
                    val haloAlpha = (coreAlphaInt * 0.45f).toInt()
                    if (haloAlpha > 1) {
                        drawHalo(canvas, drawX, drawY, haloRadius, p.colorIndex, haloAlpha)
                    }
                    corePaint.color = p.color
                    corePaint.alpha = coreAlphaInt
                    canvas.drawCircle(drawX, drawY, p.radiusPx, corePaint)

                    val glintAlpha = (coreAlphaInt * 0.65f).toInt()
                    if (glintAlpha > 2) {
                        corePaint.color = p.glintColor
                        corePaint.alpha = glintAlpha
                        canvas.drawCircle(drawX, drawY, p.radiusPx * 0.45f, corePaint)
                    }
                }
            }
        }
    }

    private fun drawHalo(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        colorIndex: Int,
        alphaInt: Int,
    ) {
        val shader = haloShaders[colorIndex]
        shaderMatrix.reset()
        shaderMatrix.setScale(radius, radius)
        shaderMatrix.postTranslate(cx, cy)
        shader.setLocalMatrix(shaderMatrix)
        haloPaint.shader = shader
        haloPaint.alpha = alphaInt
        canvas.drawCircle(cx, cy, radius, haloPaint)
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
        private const val KIND_BOKEH = 0
        private const val KIND_MOTE = 1
        private const val KIND_SPARK = 2

        private const val BOKEH_COUNT = 10
        private const val MOTE_COUNT = 24
        private const val SPARK_COUNT = 14
        private const val PARTICLE_COUNT = BOKEH_COUNT + MOTE_COUNT + SPARK_COUNT

        private const val MAX_WAVES = 3
        private const val WAVE_DURATION_SEC = 0.62f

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
