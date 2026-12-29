package com.smsagent.ui

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Physical spring parameters matching iOS CASpringAnimation / Flutter SpringDescription.
 */
data class SpringSpec(
    val stiffness: Float,
    val dampingRatio: Float,
    val mass: Float = 1f,
)

/**
 * Closed-form analytical damped harmonic oscillator.
 *
 * Interruptible mid-flight: calling [springTo] preserves current [value] and [velocity]
 * without restarting from rest, enabling fluid gesture tracking and continuous jelly motion.
 */
class SpringValue(
    initialValue: Float,
    private val restTolerance: Float = 1e-3f,
) {
    var value: Float = initialValue
        private set

    var target: Float = initialValue
        private set

    var velocity: Float = 0f
        private set

    var isRunning: Boolean = false
        private set

    private var activeSpec: SpringSpec? = null
    private var elapsedSec: Double = 0.0
    private var startX: Double = 0.0
    private var startV: Double = 0.0

    val acceleration: Float
        get() {
            val spec = activeSpec ?: return 0f
            if (!isRunning) return 0f
            val m = spec.mass.toDouble().coerceAtLeast(1e-6)
            val k = spec.stiffness.toDouble().coerceAtLeast(1e-6)
            val c = 2.0 * spec.dampingRatio.toDouble().coerceAtLeast(0.0) * sqrt(k * m)
            val disp = (value - target).toDouble()
            return ((-k * disp - c * velocity.toDouble()) / m).toFloat()
        }

    fun springTo(newTarget: Float, spec: SpringSpec, animate: Boolean = true) {
        if (!animate) {
            jumpTo(newTarget)
            return
        }
        val m = spec.mass.toDouble().coerceAtLeast(1e-6)
        val k = spec.stiffness.toDouble().coerceAtLeast(1e-6)
        val omega0 = sqrt(k / m)
        val disp = abs(value - newTarget)
        val velTol = (restTolerance * omega0).toFloat()
        if (disp <= restTolerance && abs(velocity) <= velTol) {
            jumpTo(newTarget)
            return
        }
        target = newTarget
        activeSpec = spec
        startX = (value - newTarget).toDouble()
        startV = velocity.toDouble()
        elapsedSec = 0.0
        isRunning = true
    }

    fun addVelocity(deltaV: Float, spec: SpringSpec, animate: Boolean = true) {
        if (!animate) return
        velocity += deltaV
        target = this.target
        activeSpec = spec
        startX = (value - target).toDouble()
        startV = velocity.toDouble()
        elapsedSec = 0.0
        isRunning = true
    }

    fun jumpTo(newValue: Float) {
        value = newValue
        target = newValue
        velocity = 0f
        elapsedSec = 0.0
        startX = 0.0
        startV = 0.0
        activeSpec = null
        isRunning = false
    }

    fun step(dtSec: Float): Boolean {
        if (!isRunning) return false
        val spec = activeSpec ?: run {
            isRunning = false
            return false
        }

        val dt = dtSec.coerceIn(0f, 0.05f).toDouble()
        elapsedSec += dt
        val t = elapsedSec

        val m = spec.mass.toDouble().coerceAtLeast(1e-6)
        val k = spec.stiffness.toDouble().coerceAtLeast(1e-6)
        val zeta = spec.dampingRatio.toDouble().coerceAtLeast(0.0)
        val omega0 = sqrt(k / m)
        val x0 = startX
        val v0 = startV

        val x: Double
        val v: Double
        when {
            zeta < 0.9999 -> {
                val omegaD = omega0 * sqrt(1.0 - zeta * zeta)
                val r = -zeta * omega0
                val c1 = x0
                val c2 = (v0 - r * x0) / omegaD
                val e = exp(r * t)
                val cs = cos(omegaD * t)
                val sn = sin(omegaD * t)
                x = e * (c1 * cs + c2 * sn)
                v = e * ((r * c1 + c2 * omegaD) * cs + (r * c2 - c1 * omegaD) * sn)
            }
            zeta <= 1.0001 -> {
                val r = -omega0
                val c1 = x0
                val c2 = v0 - r * x0
                val e = exp(r * t)
                x = e * (c1 + c2 * t)
                v = e * (c2 + r * (c1 + c2 * t))
            }
            else -> {
                val gamma = omega0 * sqrt(zeta * zeta - 1.0)
                val r1 = -zeta * omega0 + gamma
                val r2 = -zeta * omega0 - gamma
                val c2 = (v0 - r1 * x0) / (r2 - r1)
                val c1 = x0 - c2
                val e1 = exp(r1 * t)
                val e2 = exp(r2 * t)
                x = c1 * e1 + c2 * e2
                v = c1 * r1 * e1 + c2 * r2 * e2
            }
        }

        val nextValue = target.toDouble() + x
        if (!nextValue.isFinite() || !v.isFinite()) {
            jumpTo(target)
            return false
        }

        value = nextValue.toFloat()
        velocity = v.toFloat()

        val velTol = restTolerance * omega0
        if (abs(x) <= restTolerance && abs(v) <= velTol) {
            jumpTo(target)
            return false
        }
        return true
    }
}

/** Rubber-band damping curve matching FlClash / iOS UIScrollView overdrag physics. */
fun rubberBand(overshoot: Float, limit: Float): Float {
    if (limit <= 0f) return 0f
    return limit * (1f - 1f / (abs(overshoot) * 0.55f / limit + 1f)) * sign(overshoot)
}

/** Smooth saturation curve identical to `1 - 2 / (exp(2x) + 1)` used in FlClash jelly coupling. */
fun saturateTanh(value: Float): Float = tanh(value.toDouble()).toFloat()

fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t
