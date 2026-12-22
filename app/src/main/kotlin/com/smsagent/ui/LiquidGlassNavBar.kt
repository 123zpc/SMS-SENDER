package com.smsagent.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.smsagent.R
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Floating pill navigation bar inspired by Apple Liquid Glass / AndroidLiquidGlass:
 * - Floating translucent capsule dock
 * - Interactive sliding Glass Lens with spring physics & mid-flight stretch
 * - Specular top-left highlight & subtle chromatic dispersion rim
 * - Tiered rendering: API 33+ AGSL RuntimeShader rim shimmer, API 31+ RenderEffect blur backdrop,
 *   API 26–30 multi-layer translucent fallback.
 */
class LiquidGlassNavBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    data class TabItem(
        val id: Int,
        val label: String,
        val iconRes: Int,
    )

    private var tabs: List<TabItem> = emptyList()
    private val iconViews = mutableListOf<ImageView>()
    private val labelViews = mutableListOf<TextView>()
    private val tabContainers = mutableListOf<LinearLayout>()

    private var selectedIndex: Int = 0
    private var lensPosition: Float = 0f
    private var lensStretch: Float = 0f
    private var isDragging: Boolean = false
    private var dragStartX: Float = 0f
    private var dragStartPos: Float = 0f

    private var lensAnimator: ValueAnimator? = null
    private var stretchAnimator: ValueAnimator? = null

    private var onTabSelectedListener: ((index: Int, item: TabItem) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val itemsContainer: LinearLayout
    private val backdropView: View
    private val lensOverlay: GlassLensView

    init {
        clipChildren = false
        clipToPadding = false
        setWillNotDraw(true)

        // 1. Dedicated translucent backdrop (blurred on API 31+ without blurring foreground icons)
        backdropView = View(context).apply {
            setBackgroundResource(R.drawable.liquid_glass_dock_bg)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    setRenderEffect(
                        RenderEffect.createBlurEffect(20f, 20f, Shader.TileMode.CLAMP),
                    )
                }
            }
        }
        addView(
            backdropView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )

        // 2. Crisp glass border + sliding Liquid Glass lens layer
        lensOverlay = GlassLensView(context)
        addView(
            lensOverlay,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )

        // 3. Foreground tab buttons
        itemsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((6 * density).toInt(), (4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt())
        }
        addView(
            itemsContainer,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
    }

    fun setTabs(items: List<TabItem>, initialIndex: Int = 0) {
        tabs = items
        selectedIndex = initialIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        lensPosition = selectedIndex.toFloat()

        itemsContainer.removeAllViews()
        iconViews.clear()
        labelViews.clear()
        tabContainers.clear()

        items.forEachIndexed { index, item ->
            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = false
                isFocusable = false
            }

            val icon = ImageView(context).apply {
                setImageResource(item.iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val iconSize = (21 * density).toInt()
            container.addView(icon, LinearLayout.LayoutParams(iconSize, iconSize))

            val label = TextView(context).apply {
                text = item.label
                textSize = 10.5f
                gravity = Gravity.CENTER
                setPadding(0, (2 * density).toInt(), 0, 0)
            }
            container.addView(
                label,
                LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT),
            )

            itemsContainer.addView(
                container,
                LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f),
            )
            iconViews.add(icon)
            labelViews.add(label)
            tabContainers.add(container)
        }

        updateItemVisuals()
        lensOverlay.invalidate()
    }

    fun setOnTabSelectedListener(listener: (index: Int, item: TabItem) -> Unit) {
        onTabSelectedListener = listener
    }

    fun setSelectedTab(index: Int, notify: Boolean = false, animate: Boolean = true) {
        if (tabs.isEmpty()) return
        val clamped = index.coerceIn(0, tabs.lastIndex)
        val changed = clamped != selectedIndex
        selectedIndex = clamped
        animateLensTo(clamped.toFloat(), animate)
        updateItemVisuals(bounceIndex = if (changed && animate) clamped else -1)
        if (notify && changed) {
            onTabSelectedListener?.invoke(clamped, tabs[clamped])
        }
    }

    fun getSelectedIndex(): Int = selectedIndex

    private fun animateLensTo(target: Float, animate: Boolean) {
        lensAnimator?.cancel()
        stretchAnimator?.cancel()

        if (!animate || !MotionUtils.isAnimationEnabled()) {
            lensPosition = target
            lensStretch = 0f
            lensOverlay.invalidate()
            return
        }

        val startPos = lensPosition
        val distance = abs(target - startPos).coerceAtMost(3f)

        lensAnimator = ValueAnimator.ofFloat(startPos, target).apply {
            duration = (300L + (distance * 65L).toLong()).coerceAtMost(480L)
            interpolator = OvershootInterpolator(1.35f)
            addUpdateListener { a ->
                lensPosition = a.animatedValue as Float
                lensOverlay.invalidate()
            }
            start()
        }

        if (distance > 0.05f) {
            val peakStretch = (0.14f + distance * 0.08f).coerceAtMost(0.32f)
            stretchAnimator = ValueAnimator.ofFloat(0f, peakStretch, 0f).apply {
                duration = 320L
                addUpdateListener { a ->
                    lensStretch = a.animatedValue as Float
                    lensOverlay.invalidate()
                }
                start()
            }
        }
    }

    private fun updateItemVisuals(bounceIndex: Int = -1) {
        val activeColor = ContextCompat.getColor(context, R.color.aurora_accent)
        val inactiveColor = ContextCompat.getColor(context, R.color.aurora_nav_inactive)

        for (i in tabs.indices) {
            val isActive = i == selectedIndex
            val color = if (isActive) activeColor else inactiveColor
            iconViews[i].setColorFilter(color)
            labelViews[i].setTextColor(if (isActive) Color.WHITE else inactiveColor)

            if (i == bounceIndex && MotionUtils.isAnimationEnabled()) {
                val target = tabContainers[i]
                target.scaleX = 0.88f
                target.scaleY = 0.88f
                target.animate()
                    .scaleX(1.04f)
                    .scaleY(1.04f)
                    .setDuration(180L)
                    .withEndAction {
                        target.animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
                    }
                    .start()
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (tabs.isEmpty()) return false
        val innerPad = 6f * density
        val usableW = (width - innerPad * 2f).coerceAtLeast(1f)
        val slotW = usableW / tabs.size

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lensAnimator?.cancel()
                stretchAnimator?.cancel()
                isDragging = false
                dragStartX = event.x
                dragStartPos = lensPosition

                val tappedIdx = ((event.x - innerPad) / slotW).toInt().coerceIn(0, tabs.lastIndex)
                if (MotionUtils.isAnimationEnabled()) {
                    stretchAnimator = ValueAnimator.ofFloat(lensStretch, 0.14f).apply {
                        duration = 110L
                        addUpdateListener { a ->
                            lensStretch = a.animatedValue as Float
                            lensOverlay.invalidate()
                        }
                        start()
                    }
                }
                if (tappedIdx != selectedIndex) {
                    animateLensTo(tappedIdx.toFloat(), true)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - dragStartX
                if (abs(dx) > 6f * density) {
                    isDragging = true
                }
                if (isDragging) {
                    val targetPos = ((event.x - innerPad) / slotW - 0.5f)
                        .coerceIn(-0.08f, tabs.lastIndex + 0.08f)
                    lensPosition = targetPos
                    lensStretch = (abs(dx) / (width * 0.5f)).coerceIn(0.08f, 0.28f)
                    lensOverlay.invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val targetIndex = if (isDragging) {
                    lensPosition.roundToInt().coerceIn(0, tabs.lastIndex)
                } else {
                    ((event.x - innerPad) / slotW).toInt().coerceIn(0, tabs.lastIndex)
                }
                isDragging = false
                setSelectedTab(targetIndex, notify = true, animate = true)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        lensAnimator?.cancel()
        stretchAnimator?.cancel()
        lensAnimator = null
        stretchAnimator = null
        super.onDetachedFromWindow()
    }

    /**
     * Renders the Liquid Glass outer rim and the sliding Glass Lens capsule with
     * specular top-left highlights, chromatic dispersion edges, and optional AGSL RuntimeShader (API 33+).
     */
    private inner class GlassLensView(context: Context) : View(context) {

        private val dockBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.0f * density
        }
        private val lensFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val lensRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.35f * density
        }
        private val lensGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val dockRect = RectF()
        private val lensRect = RectF()

        private var runtimeShader: Any? = null
        private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
        }

        init {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runtimeShader = runCatching {
                    RuntimeShader(LIQUID_RIM_AGSL)
                }.getOrNull()
            }
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            dockBorderPaint.shader = LinearGradient(
                0f,
                0f,
                w.toFloat(),
                h.toFloat(),
                intArrayOf(
                    Color.parseColor("#66E2E8F0"),
                    Color.parseColor("#2460A5FA"),
                    Color.parseColor("#33818CF8"),
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val dockRadius = h * 0.5f
            val borderInset = 0.7f * density
            dockRect.set(borderInset, borderInset, w - borderInset, h - borderInset)
            canvas.drawRoundRect(dockRect, dockRadius, dockRadius, dockBorderPaint)

            if (tabs.isEmpty()) return

            val innerPad = 6f * density
            val usableW = (w - innerPad * 2f).coerceAtLeast(1f)
            val slotW = usableW / tabs.size
            val centerX = innerPad + (lensPosition + 0.5f) * slotW
            val centerY = h * 0.5f

            val baseLensW = slotW - 2f * density
            val lensW = baseLensW * (1f + lensStretch)
            val lensH = (h - 10f * density) * (1f - lensStretch * 0.14f)
            val lensRadius = lensH * 0.5f

            lensRect.set(
                (centerX - lensW * 0.5f).coerceAtLeast(innerPad * 0.7f),
                centerY - lensH * 0.5f,
                (centerX + lensW * 0.5f).coerceAtMost(w - innerPad * 0.7f),
                centerY + lensH * 0.5f,
            )

            // Soft blue outer ambient glow behind the lens
            lensGlowPaint.shader = RadialGradient(
                lensRect.centerX(),
                lensRect.centerY(),
                lensW * 0.65f,
                Color.parseColor("#3660A5FA"),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(lensRect, lensRadius, lensRadius, lensGlowPaint)

            // Translucent frosted lens fill (slightly brighter top edge)
            lensFillPaint.shader = LinearGradient(
                lensRect.left,
                lensRect.top,
                lensRect.left,
                lensRect.bottom,
                intArrayOf(
                    Color.parseColor("#38FFFFFF"),
                    Color.parseColor("#1D93C5FD"),
                    Color.parseColor("#143B82F6"),
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(lensRect, lensRadius, lensRadius, lensFillPaint)

            // Chromatic dispersion rim (top-left ice white, bottom-right cyan/indigo shimmer)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && runtimeShader is RuntimeShader) {
                try {
                    val shader = runtimeShader as RuntimeShader
                    shader.setFloatUniform("uSize", w, h)
                    shader.setFloatUniform("uLensCenter", lensRect.centerX(), lensRect.centerY())
                    shaderPaint.shader = shader
                    canvas.drawRoundRect(lensRect, lensRadius, lensRadius, shaderPaint)
                    return
                } catch (_: Throwable) {
                    // Fall through to SweepGradient rim safely
                }
            }

            lensRimPaint.shader = SweepGradient(
                lensRect.centerX(),
                lensRect.centerY(),
                intArrayOf(
                    Color.parseColor("#C8FFFFFF"),
                    Color.parseColor("#7060A5FA"),
                    Color.parseColor("#55818CF8"),
                    Color.parseColor("#8838BDF8"),
                    Color.parseColor("#C8FFFFFF"),
                ),
                floatArrayOf(0f, 0.25f, 0.5f, 0.78f, 1f),
            )
            canvas.drawRoundRect(lensRect, lensRadius, lensRadius, lensRimPaint)
        }
    }

    private companion object {
        // Lightweight AGSL chromatic refraction rim shader for API 33+ (Android 13+)
        private const val LIQUID_RIM_AGSL = """
            uniform float2 uSize;
            uniform float2 uLensCenter;
            half4 main(float2 fragCoord) {
                float2 rel = (fragCoord - uLensCenter) / max(uSize.y, 1.0);
                float angle = atan(rel.y, rel.x);
                float wave = 0.5 + 0.5 * sin(angle * 2.0 + 1.2);
                half3 ice = half3(0.92, 0.96, 1.0);
                half3 cyan = half3(0.38, 0.72, 1.0);
                half3 violet = half3(0.56, 0.52, 0.98);
                half3 tint = mix(cyan, violet, half(wave));
                half highlight = smoothstep(-0.35, 0.55, half(-rel.y * 1.4 - rel.x * 0.5));
                half3 col = mix(tint, ice, highlight * 0.8);
                return half4(col, mix(0.48, 0.86, highlight));
            }
        """
    }
}
