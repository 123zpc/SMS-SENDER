package com.smsagent.ui

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.util.AttributeSet
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.liquidglass.GlassMaterial
import com.example.liquidglass.LiquidGlassTabBar
import com.example.liquidglass.LiquidGlassView
import com.smsagent.R
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Apple iOS 26 / FlClash (`prism_ui`) inspired Liquid Glass tab bar subclassing
 * QWEA0/liquidglass [LiquidGlassView] directly.
 *
 * Replaces [LiquidGlassTabBar]'s fixed 380ms animator and ignored `ACTION_DOWN` with:
 * - Analytical closed-form springs (interruptible mid-flight) driven by a single [Choreographer] loop
 * - Immediate touch-down lift/inflate, jelly press impulse, bar swell, and finger glow wash
 * - Velocity-driven stretch and braking squash coupled to lens kinematics
 * - Delayed drop-lift so even quick taps complete a full fluid pop-and-settle cycle
 * - Rubber-band overdrag, flick velocity projection, and per-tab drag haptics
 * - API 33+ `setPrimaryShape(...)` on a MATCH_PARENT droplet overlay for pixel-aligned AGSL refraction
 */
class AppleLiquidGlassTabBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LiquidGlassView(context, attrs, defStyleAttr) {

    companion object {
        // Spring specs tuned from FlClash / prism_ui/lib/navigation_dock.dart
        private val LIFT_SPRING = SpringSpec(stiffness = 632f, dampingRatio = 0.92f)
        private val TRAVEL_SPRING = SpringSpec(stiffness = 247f, dampingRatio = 0.78f)
        private val FOLLOW_SPRING = SpringSpec(stiffness = 1024f, dampingRatio = 0.90f)
        private val JELLY_SPRING = SpringSpec(stiffness = 140f, dampingRatio = 0.38f)
        private val PRESS_SPRING = SpringSpec(stiffness = 311f, dampingRatio = 0.593f)
        private val TRACK_SPRING = SpringSpec(stiffness = 2740f, dampingRatio = 1.0f)
        private val GLOW_IN_SPRING = SpringSpec(stiffness = 3948f, dampingRatio = 1.0f)
        private val GLOW_OUT_SPRING = SpringSpec(stiffness = 158f, dampingRatio = 1.0f)

        private const val OVERDRAG_LIMIT = 0.35f
        private const val FLING_PROJECTION_SEC = 0.10f
        private const val PULL_LIMIT_RATIO = 7f / 32f
        private const val LIFT_DROP_THRESHOLD = 0.94f
        private const val LENS_ARRIVE_TOLERANCE = 0.045f
    }

    var onTabSelected: ((index: Int) -> Unit)? = null

    private var selected = 0

    var selectedIndex: Int
        get() = selected
        set(value) = selectTab(value, animate = true)

    private class TabHolder(val root: LinearLayout, val icon: ImageView?, val label: TextView)

    private val tabsRow = LinearLayout(context)
    private val tabs = mutableListOf<TabHolder>()
    private val useShaderPrimaryShape = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    private val droplet = DropletGlassView(context)

    private var isNightAppearance: Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private var selectedColor: Int = 0
    private var unselectedColor: Int = 0

    // Springs
    private val lensSpring = SpringValue(0f, restTolerance = 1e-3f)
    private val liftSpring = SpringValue(0f, restTolerance = 1e-3f)
    private val jellySpring = SpringValue(0f, restTolerance = 3e-3f)
    private val swellSpring = SpringValue(0f, restTolerance = 1e-3f)
    private val stretchSpring = SpringValue(0f, restTolerance = 0.05f)
    private val glowSpring = SpringValue(0f, restTolerance = 1e-3f)
    private val glowSpreadSpring = SpringValue(0f, restTolerance = 1e-3f)

    // Choreographer animation loop
    private val choreographer = Choreographer.getInstance()
    private var frameScheduled = false
    private var lastFrameTimeNanos = 0L

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        frameScheduled = false
        val dtSec = if (lastFrameTimeNanos == 0L) {
            1f / 60f
        } else {
            ((frameTimeNanos - lastFrameTimeNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
        }
        lastFrameTimeNanos = frameTimeNanos
        stepPhysics(dtSec)
        if (anySpringRunning() && isAttachedToWindow) {
            scheduleFrame()
        } else {
            lastFrameTimeNanos = 0L
        }
    }

    // Gesture tracking
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var velocityTracker: VelocityTracker? = null
    private var isPointerDown = false
    private var dragging = false
    private var dropping = false
    private var edgeBumped = false
    private var pressedIndex = 0
    private var downX = 0f
    private var downY = 0f
    private var glowAtX = 0f
    private var glowAtY = 0f

    // Reusable drawing geometry & paints (zero per-frame allocations)
    private val pillRect = RectF()
    private val pillPath = Path()
    private val outerRimRect = RectF()
    private val innerSpecularRect = RectF()
    private val dropletRect = RectF()
    private val shadowRect = RectF()

    private val glazePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val innerSpecularPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val glowWashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val glowRadialPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val glowRadialShader = RadialGradient(
        0f,
        0f,
        1f,
        intArrayOf(0xFFFFFFFF.toInt(), 0x66FFFFFF, 0x00FFFFFF),
        floatArrayOf(0f, 0.45f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val glowMatrix = Matrix()

    private var lastBaseW = 0
    private var lastBaseH = 0
    private var lastTabColors: IntArray = IntArray(0)

    init {
        enablePressEffect = false
        clipChildren = false
        clipToPadding = false
        setPadding(0, 0, 0, 0)
        clipToOutline = false

        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width > 0 && view.height > 0) {
                    outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
                    outline.alpha = if (isNightAppearance) 0.55f else 0.72f
                }
            }
        }

        glowRadialPaint.shader = glowRadialShader

        tabsRow.apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(5), dp(4), dp(5), dp(4))
            clipChildren = false
            clipToPadding = false
        }
        addView(
            tabsRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL),
        )

        droplet.apply {
            enablePressEffect = false
            enableBackdropBlur = false
            enableAdaptiveTint = false
            overLight = false
            enableShadow = false
            refractionOutward = false
            refractionNoFold = false
            enableSensorHighlight = true
            material = GlassMaterial.REGULAR
            cornerRadius = 999f
            visibility = GONE
        }
        val dropletLp = if (useShaderPrimaryShape) {
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        } else {
            LayoutParams(0, 0, Gravity.TOP or Gravity.START)
        }
        addView(droplet, dropletLp)

        applyAppleStyle(isNightAppearance)
    }

    fun applyAppleStyle(isNightMode: Boolean) {
        isNightAppearance = isNightMode

        // Keep overLight = false and enableAdaptiveTint = false so QWEA0/liquidglass
        // never injects dark gray/black tints into light-mode glass.
        overLight = false
        enableAdaptiveTint = false
        material = GlassMaterial.REGULAR
        cornerRadius = 999f
        bevelWidth = dpF(15f)
        refractionHeight = dpF(22f)
        refractionFalloff = 2.2f
        edgeSoftness = dpF(1.5f)
        enableSensorHighlight = true
        enableShadow = false

        if (!isNightMode) {
            blurAmount = 0.09f
            saturation = 165f
            dispersionStrength = 0.14f
            glassTint = Color.TRANSPARENT
            elevation = dpF(10f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = Color.parseColor("#1E0F172A")
                outlineSpotShadowColor = Color.parseColor("#280F172A")
            }
            selectedColor = ContextCompat.getColor(context, R.color.aurora_accent)
            unselectedColor = 0xB80F172A.toInt()
        } else {
            blurAmount = 0.12f
            saturation = 155f
            dispersionStrength = 0.16f
            setGlassTint(Color.parseColor("#141416"), 0.36f)
            elevation = dpF(12f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = Color.parseColor("#55000000")
                outlineSpotShadowColor = Color.parseColor("#70000000")
            }
            selectedColor = Color.parseColor("#60A5FA")
            unselectedColor = 0xB8E4E4E7.toInt()
        }

        droplet.apply {
            overLight = false
            enableAdaptiveTint = false
            enableBackdropBlur = false
            material = GlassMaterial.REGULAR
            cornerRadius = 999f
            enableSensorHighlight = true
        }

        rebuildRimShaders(width, height)
        droplet.updatePalette(isNightMode)
        invalidateOutline()
        lastTabColors = IntArray(tabs.size)
        applyVisualState()
        invalidate()
    }

    override fun onAppearanceChanged(isOverLight: Boolean) {
        // Deliberately do NOT call super.onAppearanceChanged(isOverLight), which would flip
        // overLight = true and inject muddy darkening on light backgrounds.
        lastTabColors = IntArray(tabs.size)
        applyTabAppearance(liftSpring.value.coerceIn(0f, 1f))
    }

    fun setTabs(items: List<LiquidGlassTabBar.TabItem>) {
        tabsRow.removeAllViews()
        tabs.clear()

        items.forEach { item ->
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                clipChildren = false
                clipToPadding = false
            }
            var icon: ImageView? = null
            val label: TextView
            if (item.icon != null) {
                root.setPadding(dp(2), dp(6), dp(2), dp(6))
                icon = ImageView(context).apply { setImageDrawable(item.icon) }
                root.addView(icon, LinearLayout.LayoutParams(dp(26), dp(26)))
                label = TextView(context).apply {
                    text = item.title
                    textSize = 10f
                    maxLines = 1
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                }
                root.addView(
                    label,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(2) },
                )
            } else {
                root.setPadding(dp(4), dp(12), dp(4), dp(12))
                label = TextView(context).apply {
                    text = item.title
                    textSize = 14f
                    maxLines = 1
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                }
                root.addView(label)
            }
            tabs += TabHolder(root, icon, label)
            tabsRow.addView(root, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }

        selected = 0
        pressedIndex = 0
        isPointerDown = false
        dragging = false
        dropping = false
        lensSpring.jumpTo(0f)
        liftSpring.jumpTo(0f)
        jellySpring.jumpTo(0f)
        swellSpring.jumpTo(0f)
        stretchSpring.jumpTo(0f)
        glowSpring.jumpTo(0f)
        glowSpreadSpring.jumpTo(0f)
        lastTabColors = IntArray(tabs.size)
        lastBaseW = 0
        lastBaseH = 0
        droplet.visibility = if (tabs.isEmpty()) GONE else VISIBLE
        applyVisualState()
        requestLayout()
    }

    private fun selectTab(index: Int, animate: Boolean) {
        val lastIdx = (tabs.size - 1).coerceAtLeast(0)
        val clamped = index.coerceIn(0, lastIdx)
        val changed = clamped != selected
        selected = clamped

        val animEnabled = animate && width > 0 && tabs.isNotEmpty() && MotionUtils.isAnimationEnabled()
        if (animEnabled) {
            if (changed || abs(lensSpring.value - clamped) > 0.01f) {
                dropping = true
                liftSpring.springTo(1f, LIFT_SPRING, true)
                lensSpring.springTo(clamped.toFloat(), TRAVEL_SPRING, true)
                scheduleFrame()
            }
        } else {
            dropping = false
            lensSpring.jumpTo(clamped.toFloat())
            liftSpring.jumpTo(0f)
            jellySpring.jumpTo(0f)
            applyVisualState()
        }

        if (changed) onTabSelected?.invoke(clamped)
    }

    // ==================== Layout & Drawing ====================

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildRimShaders(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (tabs.isEmpty() || width <= 0 || height <= 0) {
            droplet.visibility = GONE
            return
        }
        droplet.visibility = VISIBLE
        if (!anySpringRunning() && !isPointerDown) {
            lensSpring.jumpTo(selected.toFloat())
            liftSpring.jumpTo(0f)
            jellySpring.jumpTo(0f)
        }
        applyVisualState()
    }

    private fun rebuildRimShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return

        val wf = w.toFloat()
        val hf = h.toFloat()
        val r = hf / 2f
        val outerInset = dpF(0.4f)
        val innerInset = dpF(1.1f)

        pillRect.set(0f, 0f, wf, hf)
        pillPath.reset()
        pillPath.addRoundRect(pillRect, r, r, Path.Direction.CW)

        outerRimPaint.strokeWidth = dpF(0.75f)
        outerRimRect.set(outerInset, outerInset, wf - outerInset, hf - outerInset)
        innerSpecularPaint.strokeWidth = dpF(1.15f)
        innerSpecularRect.set(innerInset, innerInset, wf - innerInset, hf - innerInset)

        if (!isNightAppearance) {
            glazePaint.shader = LinearGradient(
                0f, 0f, 0f, hf,
                intArrayOf(0x64FFFFFF, 0x3AFFFFFF, 0x52FFFFFF),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP,
            )
            outerRimPaint.color = 0x180F172A
            innerSpecularPaint.shader = LinearGradient(
                0f, 0f, wf * 0.35f, hf,
                intArrayOf(0xF8FFFFFF.toInt(), 0x34FFFFFF, 0xB8FFFFFF.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
        } else {
            glazePaint.shader = LinearGradient(
                0f, 0f, 0f, hf,
                intArrayOf(0x22FFFFFF, 0x08FFFFFF, 0x12FFFFFF),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP,
            )
            outerRimPaint.color = 0x2AFFFFFF
            innerSpecularPaint.shader = LinearGradient(
                0f, 0f, wf * 0.35f, hf,
                intArrayOf(0x66FFFFFF, 0x14FFFFFF, 0x40FFFFFF),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val r = height / 2f
        val outerR = (r - dpF(0.4f)).coerceAtLeast(0f)
        val innerR = (r - dpF(1.1f)).coerceAtLeast(0f)

        canvas.drawRoundRect(pillRect, r, r, glazePaint)

        // Finger touch glow wash inside the pill
        val glow = glowSpring.value.coerceIn(0f, 1f)
        if (glow > 0.002f) {
            val save = canvas.save()
            canvas.clipPath(pillPath)
            val washAlpha = (glow * glow * if (isNightAppearance) 22f else 28f).toInt().coerceIn(0, 255)
            glowWashPaint.color = Color.argb(washAlpha, 255, 255, 255)
            canvas.drawRect(pillRect, glowWashPaint)

            val radius = dpF(28f) * (1f + 3f * glowSpreadSpring.value.coerceIn(0f, 1f))
            glowMatrix.reset()
            glowMatrix.setScale(radius, radius)
            glowMatrix.postTranslate(glowAtX, glowAtY)
            glowRadialShader.setLocalMatrix(glowMatrix)
            val spotAlpha = (glow * glow * if (isNightAppearance) 42f else 56f).toInt().coerceIn(0, 255)
            glowRadialPaint.alpha = spotAlpha
            canvas.drawCircle(glowAtX, glowAtY, radius, glowRadialPaint)
            canvas.restoreToCount(save)
        }

        // Guard lifted droplet shadow with droplet.visibility == VISIBLE so BackdropCapture
        // (which marks droplet INVISIBLE via setTransitionVisibility) never refracts its own shadow.
        val lift = liftSpring.value.coerceIn(0f, 1f)
        if (droplet.visibility == VISIBLE && lift > 0.01f && !dropletRect.isEmpty) {
            drawDropletShadow(canvas, dropletRect, lift)
        }

        canvas.drawRoundRect(outerRimRect, outerR, outerR, outerRimPaint)
        canvas.drawRoundRect(innerSpecularRect, innerR, innerR, innerSpecularPaint)
    }

    private fun drawDropletShadow(canvas: Canvas, rect: RectF, lift: Float) {
        val baseDark = isNightAppearance
        val dr = rect.height() / 2f

        // Layer 1: wide soft ambient shadow
        shadowPaint.color = if (baseDark) {
            Color.argb((lift * 28f).toInt(), 0, 0, 0)
        } else {
            Color.argb((lift * 8f).toInt(), 15, 23, 42)
        }
        val pad1 = dpF(3.5f)
        val offY1 = dpF(4.5f)
        shadowRect.set(rect.left - pad1, rect.top - pad1 + offY1, rect.right + pad1, rect.bottom + pad1 + offY1)
        canvas.drawRoundRect(shadowRect, dr + pad1, dr + pad1, shadowPaint)

        // Layer 2: mid drop shadow
        shadowPaint.color = if (baseDark) {
            Color.argb((lift * 36f).toInt(), 0, 0, 0)
        } else {
            Color.argb((lift * 12f).toInt(), 15, 23, 42)
        }
        val pad2 = dpF(1.5f)
        val offY2 = dpF(3.0f)
        shadowRect.set(rect.left - pad2, rect.top - pad2 + offY2, rect.right + pad2, rect.bottom + pad2 + offY2)
        canvas.drawRoundRect(shadowRect, dr + pad2, dr + pad2, shadowPaint)

        // Layer 3: tight contact shadow
        shadowPaint.color = if (baseDark) {
            Color.argb((lift * 44f).toInt(), 0, 0, 0)
        } else {
            Color.argb((lift * 16f).toInt(), 15, 23, 42)
        }
        val offY3 = dpF(1.8f)
        shadowRect.set(rect.left, rect.top + offY3, rect.right, rect.bottom + offY3)
        canvas.drawRoundRect(shadowRect, dr, dr, shadowPaint)
    }

    // ==================== Touch & Gesture Physics ====================

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (tabs.isEmpty() || width <= 0) return super.onTouchEvent(event)
        val animEnabled = MotionUtils.isAnimationEnabled()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }

                isPointerDown = true
                dragging = false
                dropping = false
                edgeBumped = false
                downX = event.x
                downY = event.y
                glowAtX = event.x
                glowAtY = event.y
                pressedIndex = indexAtPosition(positionAtX(event.x))

                glowSpreadSpring.jumpTo(0f)
                glowSpring.springTo(1f, GLOW_IN_SPRING, animEnabled)
                swellSpring.springTo(1f, PRESS_SPRING, animEnabled)
                liftSpring.springTo(1f, LIFT_SPRING, animEnabled)
                // Tactile water-droplet flatten/widen impulse right under the fingertip.
                jellySpring.addVelocity(1.55f, JELLY_SPRING, animEnabled)
                Haptics.press(context)

                if (pressedIndex != selected) {
                    lensSpring.springTo(pressedIndex.toFloat(), TRAVEL_SPRING, animEnabled)
                }
                applyVisualState()
                scheduleFrame()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                glowAtX = event.x
                glowAtY = event.y
                invalidate()

                if (!dragging && abs(event.x - downX) > touchSlop) {
                    dragging = true
                }
                if (dragging) {
                    val overshoot = event.x - event.x.coerceIn(0f, width.toFloat())
                    val pullLimit = height * PULL_LIMIT_RATIO
                    stretchSpring.springTo(rubberBand(overshoot, pullLimit), TRACK_SPRING, animEnabled)
                    if (abs(overshoot) > touchSlop * 0.5f) {
                        if (!edgeBumped) {
                            edgeBumped = true
                            Haptics.edgeBump(context)
                        }
                    } else if (overshoot == 0f) {
                        edgeBumped = false
                    }

                    val pos = positionAtX(event.x)
                    lensSpring.springTo(pos, FOLLOW_SPRING, animEnabled)
                    val idx = indexAtPosition(pos)
                    if (idx != pressedIndex) {
                        pressedIndex = idx
                        Haptics.detent(context)
                    }
                }
                scheduleFrame()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val commit = event.actionMasked == MotionEvent.ACTION_UP
                isPointerDown = false

                var finalIndex = pressedIndex
                if (commit && dragging) {
                    val pitch = tabWidth().coerceAtLeast(1f)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    val lead = (vx / pitch) * FLING_PROJECTION_SEC
                    val lastIdx = (tabs.size - 1).coerceAtLeast(0)
                    val projected = (lensSpring.target + lead).roundToInt()
                        .coerceIn(pressedIndex - 1, pressedIndex + 1)
                        .coerceIn(0, lastIdx)
                    if (projected != pressedIndex) {
                        finalIndex = projected
                    }
                }
                velocityTracker?.recycle()
                velocityTracker = null

                val targetIdx = if (commit) finalIndex else selected
                dragging = false
                dropping = true

                lensSpring.springTo(targetIdx.toFloat(), TRAVEL_SPRING, animEnabled)
                if (targetIdx == selected) {
                    jellySpring.addVelocity(-0.85f, JELLY_SPRING, animEnabled)
                }

                swellSpring.springTo(0f, PRESS_SPRING, animEnabled)
                stretchSpring.springTo(0f, PRESS_SPRING, animEnabled)
                glowSpring.springTo(0f, GLOW_OUT_SPRING, animEnabled)
                glowSpreadSpring.springTo(1f, GLOW_OUT_SPRING, animEnabled)

                if (commit && targetIdx != selected) {
                    selected = targetIdx
                    Haptics.select(context)
                    onTabSelected?.invoke(targetIdx)
                }

                if (!animEnabled) {
                    dropping = false
                    liftSpring.jumpTo(0f)
                    jellySpring.jumpTo(0f)
                    applyVisualState()
                } else {
                    maybeDropLift()
                    scheduleFrame()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    // ==================== Spring Simulation Step ====================

    private fun scheduleFrame() {
        if (frameScheduled || !isAttachedToWindow) return
        frameScheduled = true
        choreographer.postFrameCallback(frameCallback)
    }

    private fun anySpringRunning(): Boolean =
        lensSpring.isRunning ||
            liftSpring.isRunning ||
            jellySpring.isRunning ||
            swellSpring.isRunning ||
            stretchSpring.isRunning ||
            glowSpring.isRunning ||
            glowSpreadSpring.isRunning

    private fun stepPhysics(dtSec: Float) {
        lensSpring.step(dtSec)
        liftSpring.step(dtSec)
        swellSpring.step(dtSec)
        stretchSpring.step(dtSec)
        glowSpring.step(dtSec)
        glowSpreadSpring.step(dtSec)

        // Velocity-driven stretch and braking squash matching FlClash `_wobble()`
        val animEnabled = MotionUtils.isAnimationEnabled()
        val jellyTarget = if (lensSpring.isRunning || abs(lensSpring.velocity) > 0.05f) {
            val v = lensSpring.velocity
            val braking = max(0f, -lensSpring.acceleration * sign(v))
            0.24f * saturateTanh(abs(v) / 2.8f) - 0.16f * saturateTanh(braking / 22f)
        } else {
            0f
        }
        if (abs(jellyTarget - jellySpring.target) > 0.002f) {
            jellySpring.springTo(jellyTarget, JELLY_SPRING, animEnabled)
        }
        jellySpring.step(dtSec)

        // Keep droplet lifted until rise finishes and lens arrives at target
        maybeDropLift()
        applyVisualState()
    }

    private fun maybeDropLift() {
        if (!dropping || isPointerDown) return
        if (liftSpring.value < LIFT_DROP_THRESHOLD) return
        if (abs(lensSpring.target - lensSpring.value) > LENS_ARRIVE_TOLERANCE) return
        dropping = false
        liftSpring.springTo(0f, LIFT_SPRING, MotionUtils.isAnimationEnabled())
    }

    // ==================== Visual Application ====================

    private fun rowInnerStart(): Float = (tabsRow.left + tabsRow.paddingLeft).toFloat()

    private fun tabWidth(): Float {
        if (tabs.isEmpty()) return 0f
        val innerW = (tabsRow.width - tabsRow.paddingLeft - tabsRow.paddingRight).coerceAtLeast(0)
        return innerW.toFloat() / tabs.size
    }

    private fun positionAtX(x: Float): Float {
        val tw = tabWidth()
        if (tabs.isEmpty() || tw <= 0f) return 0f
        val rawPos = (x - rowInnerStart()) / tw - 0.5f
        val last = (tabs.size - 1).toFloat()
        return when {
            rawPos < 0f -> rubberBand(rawPos, OVERDRAG_LIMIT)
            rawPos > last -> last + rubberBand(rawPos - last, OVERDRAG_LIMIT)
            else -> rawPos
        }
    }

    private fun indexAtPosition(pos: Float): Int =
        pos.roundToInt().coerceIn(0, (tabs.size - 1).coerceAtLeast(0))

    private fun applyVisualState() {
        val wBar = width.toFloat()
        val hBar = height.toFloat()
        val tw = tabWidth()
        if (wBar <= 0f || hBar <= 0f || tw <= 0f || tabs.isEmpty()) {
            droplet.visibility = GONE
            return
        }
        if (droplet.visibility != VISIBLE) {
            droplet.visibility = VISIBLE
        }

        val lift = liftSpring.value.coerceIn(0f, 1.15f)
        val liftClamped = lift.coerceIn(0f, 1f)
        val jelly = jellySpring.value.coerceIn(-0.28f, 0.32f)

        // Concentric-safe capsule geometry that squishes against pill walls during overdrag
        val baseW = tw
        val baseH = (hBar - dpF(10f)).coerceAtLeast(dpF(36f))
        val grownW = baseW + dpF(14f) * lift
        val grownH = baseH + dpF(8f) * lift
        val rawW = grownW * (1f + jelly)
        val rawH = grownH * (1f - jelly * 1.35f)
        val dropH = rawH.coerceIn(dpF(34f), (hBar - dpF(3f)).coerceAtLeast(dpF(34f)))
        val marginY = ((hBar - dropH) / 2f).coerceAtLeast(dpF(1.5f))

        val cx = rowInnerStart() + (lensSpring.value + 0.5f) * tw
        val minX = marginY
        val maxX = (wBar - marginY).coerceAtLeast(minX + 1f)
        val maxAllowedW = (maxX - minX).coerceAtLeast(1f)
        val minDropW = (baseW * 0.78f).coerceAtMost(maxAllowedW)

        var left = cx - rawW / 2f
        var right = cx + rawW / 2f
        if (left < minX) {
            val squish = minX - left
            left = minX
            right = (right - squish * 0.35f).coerceAtLeast(left + minDropW).coerceAtMost(maxX)
        } else if (right > maxX) {
            val squish = right - maxX
            right = maxX
            left = (left + squish * 0.35f).coerceAtMost(right - minDropW).coerceAtLeast(minX)
        }
        if (right - left > maxAllowedW) {
            left = minX
            right = maxX
        }
        dropletRect.set(left, marginY, right, marginY + dropH)

        // Optical liquid morphing: resting tinted pill clears into a magnifying water lens on lift
        droplet.bevelWidth = lerpF(dpF(8f), dpF(16f), liftClamped)
        droplet.refractionHeight = lerpF(dpF(5f), dpF(20f), liftClamped)
        droplet.refractionFalloff = lerpF(2.2f, 1.85f, liftClamped)
        droplet.dispersionStrength = lerpF(0.05f, 0.28f, liftClamped)
        droplet.saturation = lerpF(135f, 175f, liftClamped)
        droplet.edgeHighlightOpacity = lerpF(65f, 100f, liftClamped)
        if (!isNightAppearance) {
            droplet.setGlassTint(0x3B82F6, lerpF(0.13f, 0.025f, liftClamped))
        } else {
            droplet.setGlassTint(0x93C5FD, lerpF(0.16f, 0.045f, liftClamped))
        }

        if (useShaderPrimaryShape) {
            droplet.setShapeBounds(dropletRect, liftClamped)
            droplet.setPrimaryShape(dropletRect, dropletRect.height() / 2f)
        } else {
            val bw = baseW.roundToInt().coerceAtLeast(1)
            val bh = baseH.roundToInt().coerceAtLeast(1)
            if (bw != lastBaseW || bh != lastBaseH) {
                lastBaseW = bw
                lastBaseH = bh
                val lp = droplet.layoutParams as LayoutParams
                lp.width = bw
                lp.height = bh
                droplet.layoutParams = lp
            }
            droplet.translationX = dropletRect.centerX() - bw / 2f
            droplet.translationY = dropletRect.centerY() - bh / 2f
            droplet.scaleX = dropletRect.width() / bw
            droplet.scaleY = dropletRect.height() / bh
            droplet.setShapeBounds(null, liftClamped)
        }
        droplet.invalidate()

        // Whole-bar elastic swell and edge pull
        val swell = swellSpring.value
        val swellScale = 1f + swell * min(0.042f, dpF(12f) / wBar.coerceAtLeast(1f))
        val pull = stretchSpring.value
        scaleX = swellScale * (1f + abs(pull) / wBar.coerceAtLeast(1f) * 0.45f)
        scaleY = swellScale
        translationX = pull
        translationY = -dpF(1.2f) * swell.coerceAtLeast(0f)

        applyTabAppearance(liftClamped)
        invalidate()
    }

    private fun applyTabAppearance(liftClamped: Float) {
        if (lastTabColors.size != tabs.size) {
            lastTabColors = IntArray(tabs.size)
        }
        val lensPos = lensSpring.value
        for (i in tabs.indices) {
            val tab = tabs[i]
            val overlap = (1f - abs(lensPos - i)).coerceIn(0f, 1f)
            val color = lerpColor(unselectedColor, selectedColor, overlap)
            if (lastTabColors[i] != color) {
                lastTabColors[i] = color
                val tintList = ColorStateList.valueOf(color)
                tab.icon?.imageTintList = tintList
                tab.label.setTextColor(color)
            }
            val s = 1f + 0.13f * liftClamped * overlap
            tab.root.scaleX = s
            tab.root.scaleY = s
            tab.root.translationY = -dpF(1f) * liftClamped * overlap
        }
    }

    override fun onDetachedFromWindow() {
        choreographer.removeFrameCallback(frameCallback)
        frameScheduled = false
        lastFrameTimeNanos = 0L
        velocityTracker?.recycle()
        velocityTracker = null
        isPointerDown = false
        dragging = false
        dropping = false

        lensSpring.jumpTo(selected.toFloat())
        liftSpring.jumpTo(0f)
        jellySpring.jumpTo(0f)
        swellSpring.jumpTo(0f)
        stretchSpring.jumpTo(0f)
        glowSpring.jumpTo(0f)
        glowSpreadSpring.jumpTo(0f)

        scaleX = 1f
        scaleY = 1f
        translationX = 0f
        translationY = 0f
        super.onDetachedFromWindow()
    }

    private fun lerpColor(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        val aa = Color.alpha(a)
        val ar = Color.red(a)
        val ag = Color.green(a)
        val ab = Color.blue(a)
        return Color.argb(
            (aa + (Color.alpha(b) - aa) * k).roundToInt(),
            (ar + (Color.red(b) - ar) * k).roundToInt(),
            (ag + (Color.green(b) - ag) * k).roundToInt(),
            (ab + (Color.blue(b) - ab) * k).roundToInt(),
        )
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float): Float = v * resources.displayMetrics.density

    /**
     * Inner crystal water-droplet lens view. Draws a crisp specular rim along the current
     * animated shape bounds whose brightness lifts with the spring physics.
     */
    private class DropletGlassView(context: Context) : LiquidGlassView(context) {
        private val shapeBounds = RectF()
        private var hasExplicitBounds = false
        private var currentLift = 0f
        private var isNight = false

        private val rimRect = RectF()
        private val innerRect = RectF()
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val specPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val specMatrix = Matrix()
        private var specShader: LinearGradient? = null

        init {
            updatePalette(false)
        }

        fun updatePalette(night: Boolean) {
            isNight = night
            val d = resources.displayMetrics.density
            rimPaint.strokeWidth = 0.7f * d
            specPaint.strokeWidth = 1.25f * d
            if (!night) {
                rimPaint.color = 0x1A0F172A
                specShader = LinearGradient(
                    0f, 0f, 0.35f, 1f,
                    intArrayOf(0xFAFFFFFF.toInt(), 0x28FFFFFF, 0xC4FFFFFF.toInt()),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
            } else {
                rimPaint.color = 0x38FFFFFF
                specShader = LinearGradient(
                    0f, 0f, 0.35f, 1f,
                    intArrayOf(0xA6FFFFFF.toInt(), 0x18FFFFFF, 0x5EFFFFFF),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            specPaint.shader = specShader
        }

        fun setShapeBounds(bounds: RectF?, lift: Float) {
            currentLift = lift.coerceIn(0f, 1f)
            if (bounds != null) {
                shapeBounds.set(bounds)
                hasExplicitBounds = true
            } else {
                hasExplicitBounds = false
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val bounds = if (hasExplicitBounds) {
                shapeBounds
            } else {
                if (width <= 0 || height <= 0) return
                shapeBounds.set(0f, 0f, width.toFloat(), height.toFloat())
                shapeBounds
            }
            if (bounds.width() <= 2f || bounds.height() <= 2f) return

            val d = resources.displayMetrics.density
            val outerInset = 0.35f * d
            val innerInset = 1.05f * d
            rimRect.set(
                bounds.left + outerInset,
                bounds.top + outerInset,
                bounds.right - outerInset,
                bounds.bottom - outerInset,
            )
            innerRect.set(
                bounds.left + innerInset,
                bounds.top + innerInset,
                bounds.right - innerInset,
                bounds.bottom - innerInset,
            )

            val outerR = (rimRect.height() / 2f).coerceAtLeast(0f)
            val innerR = (innerRect.height() / 2f).coerceAtLeast(0f)

            val shader = specShader
            if (shader != null) {
                specMatrix.reset()
                specMatrix.setScale(innerRect.width().coerceAtLeast(1f), innerRect.height().coerceAtLeast(1f))
                specMatrix.postTranslate(innerRect.left, innerRect.top)
                shader.setLocalMatrix(specMatrix)
            }

            val rimBase = if (isNight) 0x38 else 0x1A
            val rimAlpha = (rimBase + ((if (isNight) 0x26 else 0x12) * currentLift)).roundToInt().coerceIn(0, 255)
            rimPaint.alpha = rimAlpha
            canvas.drawRoundRect(rimRect, outerR, outerR, rimPaint)

            val specFactor = 0.55f + 0.45f * currentLift
            specPaint.alpha = (specFactor * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawRoundRect(innerRect, innerR, innerR, specPaint)
        }
    }
}
