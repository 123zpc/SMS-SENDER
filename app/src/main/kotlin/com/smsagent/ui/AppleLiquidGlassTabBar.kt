package com.smsagent.ui

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.liquidglass.GlassMaterial
import com.example.liquidglass.LiquidGlassTabBar
import com.example.liquidglass.LiquidGlassView
import com.smsagent.R

/**
 * Apple iOS 26-inspired Liquid Glass tab bar subclassing QWEA0/liquidglass [LiquidGlassTabBar].
 *
 * Key fixes over the raw library defaults:
 * - Keeps `overLight = false` and `enableAdaptiveTint = false` on both the bar and its internal
 *   droplet so QWEA0/liquidglass never injects `0x33000000` (20% black) or the 22% darkening curve
 *   that makes light-mode glass look muddy gray.
 * - Raises vibrancy saturation, crystal refraction, and specular rim highlights with a luminous
 *   white/ice glaze and soft hardware elevation shadow.
 * - Manages tab icon/label colors directly without calling `super.onAppearanceChanged(true)`
 *   (which would flip `droplet.overLight = true`).
 */
class AppleLiquidGlassTabBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LiquidGlassTabBar(context, attrs, defStyleAttr) {

    private val tabsRow: LinearLayout?
        get() = getChildAt(0) as? LinearLayout

    private val dropletView: LiquidGlassView?
        get() = getChildAt(1) as? LiquidGlassView

    private var isNightAppearance: Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private var lastStyledSelected: Int = -1
    private var lastStyledNight: Boolean? = null
    private var lastStyledCount: Int = -1

    private val glazePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val innerSpecularPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val pillRect = RectF()
    private val outerRimRect = RectF()
    private val innerSpecularRect = RectF()

    init {
        clipToOutline = false
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width > 0 && view.height > 0) {
                    outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
                    outline.alpha = if (isNightAppearance) 0.55f else 0.72f
                }
            }
        }
        applyAppleStyle(isNightAppearance)
    }

    fun applyAppleStyle(isNightMode: Boolean) {
        isNightAppearance = isNightMode

        // Keep overLight = false and enableAdaptiveTint = false to prevent gray/black tint injection.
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
            selectedTintColor = ContextCompat.getColor(context, R.color.aurora_accent)
        } else {
            blurAmount = 0.12f
            saturation = 155f
            dispersionStrength = 0.16f
            setGlassTint(Color.parseColor("#141E33"), 0.30f)
            elevation = dpF(12f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = Color.parseColor("#55000000")
                outlineSpotShadowColor = Color.parseColor("#70000000")
            }
            selectedTintColor = Color.parseColor("#60A5FA")
        }

        dropletView?.apply {
            overLight = false
            enableAdaptiveTint = false
            enableBackdropBlur = false
            material = GlassMaterial.REGULAR
            cornerRadius = 999f
            bevelWidth = dpF(10f)
            refractionHeight = dpF(5.5f)
            dispersionStrength = 0.08f
            saturation = 135f
            enableSensorHighlight = true
            if (!isNightMode) {
                setGlassTint(Color.parseColor("#3B82F6"), 0.13f)
            } else {
                setGlassTint(Color.parseColor("#93C5FD"), 0.15f)
            }
        }

        rebuildRimShaders(width, height)
        invalidateOutline()
        syncAppleTabColors(force = true)
        invalidate()
    }

    override fun onAppearanceChanged(isOverLight: Boolean) {
        // Deliberately do NOT call super.onAppearanceChanged(isOverLight), which would set
        // droplet.overLight = true and inject 0x33000000 black into the droplet shader.
        syncAppleTabColors(force = true)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildRimShaders(w, h)
    }

    private fun rebuildRimShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return

        val wf = w.toFloat()
        val hf = h.toFloat()
        val outerInset = dpF(0.4f)
        val innerInset = dpF(1.1f)

        pillRect.set(0f, 0f, wf, hf)
        outerRimPaint.strokeWidth = dpF(0.75f)
        outerRimRect.set(outerInset, outerInset, wf - outerInset, hf - outerInset)
        innerSpecularPaint.strokeWidth = dpF(1.15f)
        innerSpecularRect.set(innerInset, innerInset, wf - innerInset, hf - innerInset)

        if (!isNightAppearance) {
            glazePaint.shader = LinearGradient(
                0f,
                0f,
                0f,
                hf,
                intArrayOf(0x68FFFFFF, 0x42FFFFFF, 0x56FFFFFF),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP,
            )
            outerRimPaint.color = 0x180F172A
            innerSpecularPaint.shader = LinearGradient(
                0f,
                0f,
                wf * 0.35f,
                hf,
                intArrayOf(0xFAFFFFFF.toInt(), 0x38FFFFFF, 0xB8FFFFFF.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
        } else {
            glazePaint.shader = LinearGradient(
                0f,
                0f,
                0f,
                hf,
                intArrayOf(0x22FFFFFF, 0x08FFFFFF, 0x12FFFFFF),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP,
            )
            outerRimPaint.color = 0x2AFFFFFF
            innerSpecularPaint.shader = LinearGradient(
                0f,
                0f,
                wf * 0.35f,
                hf,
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
        canvas.drawRoundRect(outerRimRect, outerR, outerR, outerRimPaint)
        canvas.drawRoundRect(innerSpecularRect, innerR, innerR, innerSpecularPaint)
    }

    override fun dispatchDraw(canvas: Canvas) {
        syncAppleTabColors(force = false)
        super.dispatchDraw(canvas)
    }

    private fun syncAppleTabColors(force: Boolean) {
        val row = tabsRow ?: return
        val sel = selectedIndex
        val count = row.childCount
        if (!force && sel == lastStyledSelected && isNightAppearance == lastStyledNight && count == lastStyledCount) {
            return
        }
        lastStyledSelected = sel
        lastStyledNight = isNightAppearance
        lastStyledCount = count

        val selectedColor = if (isNightAppearance) {
            Color.parseColor("#60A5FA")
        } else {
            ContextCompat.getColor(context, R.color.aurora_accent)
        }
        val unselectedColor = if (isNightAppearance) {
            0xB8E2E8F0.toInt()
        } else {
            0xB80F172A.toInt()
        }

        for (i in 0 until count) {
            val tabGroup = row.getChildAt(i) as? ViewGroup ?: continue
            val color = if (i == sel) selectedColor else unselectedColor
            val tintList = ColorStateList.valueOf(color)
            for (j in 0 until tabGroup.childCount) {
                when (val child = tabGroup.getChildAt(j)) {
                    is ImageView -> child.imageTintList = tintList
                    is TextView -> child.setTextColor(color)
                }
            }
        }
    }

    private fun dpF(v: Float): Float = v * resources.displayMetrics.density
}
