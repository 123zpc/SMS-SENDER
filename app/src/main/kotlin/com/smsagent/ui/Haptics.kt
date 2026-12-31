package com.smsagent.ui

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.annotation.RequiresApi
import com.smsagent.ui.HapticPatterns.HapticCue
import com.smsagent.ui.HapticPatterns.PrimitiveKind

/**
 * 线性马达触感引擎（参考多邻国 / Apple Taptic Engine 调教）：
 *
 * - Android 11+/12+ 优先使用 VibrationEffect.Composition 原语序列，实现起振利落、
 *   有轻重缓急与音阶感的多段触感（成功三连扬、失败低频双顿、开关升降调、按压微落点、越界阻尼回弹）。
 * - Android 13+ 使用 VibrationAttributes.USAGE_TOUCH，确保按系统触摸反馈通道调度。
 * - 不支持原语时，多段语义效果走短促振幅调制波形（单脉冲 <= 25ms），避免平顶嗡嗡感。
 * - 内置优先级抢占与冷却节流：轻按压（PRESS）绝不会挡住紧随其后的落点（SELECT）或结果反馈。
 */
object Haptics {
    private const val PREFS_NAME = "sms_agent_haptics_prefs"
    private const val KEY_ENABLED = "haptics_enabled"

    private class HapticCaps(
        val hasAmplitudeControl: Boolean,
        val supportedPrimitives: Set<PrimitiveKind>,
    )

    private val stateLock = Any()
    private var cachedCaps: HapticCaps? = null
    private var cachedVibrator: Vibrator? = null
    private var lastPlayedMs: Long = 0L
    private var lastPriority: Int = 0

    private val touchAudioAttributes: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .build()
    }

    private val touchVibrationAttributes: Any? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
        } else {
            null
        }
    }

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** 极轻按压：主要操作按钮按下瞬间的机械微落点。 */
    fun press(context: Context) {
        play(context, HapticCue.PRESS)
    }

    /** 表冠刻度感：滑过导航栏标签、勾选条目、点击变量芯片。 */
    fun detent(context: Context) {
        play(context, HapticCue.DETENT)
    }

    /** 边界阻尼轻撞：拖动液态玻璃底栏超出边界时的回弹提醒。 */
    fun edgeBump(context: Context) {
        play(context, HapticCue.EDGE_BUMP)
    }

    /** 清脆轻点：常规按钮、信息图标、次级操作。 */
    fun tick(context: Context) {
        play(context, HapticCue.TICK)
    }

    /** 落点回弹：切换底部导航完成提交。 */
    fun select(context: Context) {
        play(context, HapticCue.SELECT)
    }

    /** 开关切换：开启时微升、关闭时轻落。 */
    fun toggle(context: Context, checked: Boolean) {
        play(context, if (checked) HapticCue.TOGGLE_ON else HapticCue.TOGGLE_OFF)
    }

    /** 长按或弹窗确认：上扬双拍点按。 */
    fun confirm(context: Context) {
        play(context, HapticCue.CONFIRM)
    }

    /** 破坏性操作确认：清空脚本/日志时的沉稳双顿。 */
    fun destructive(context: Context) {
        play(context, HapticCue.DESTRUCTIVE)
    }

    /** 成功反馈：多邻国式轻快三连扬。 */
    fun success(context: Context) {
        play(context, HapticCue.SUCCESS)
    }

    /** 失败反馈：利落的低频双顿。 */
    fun error(context: Context) {
        play(context, HapticCue.ERROR)
    }

    private fun play(context: Context, cue: HapticCue) {
        if (!isEnabled(context)) return
        val vibrator = getVibrator(context) ?: return
        if (!runCatching { vibrator.hasVibrator() }.getOrDefault(false)) return

        val nowMs = SystemClock.elapsedRealtime()
        val caps = synchronized(stateLock) {
            if (!HapticPatterns.shouldPlay(cue, nowMs, lastPlayedMs, lastPriority)) {
                return
            }
            lastPlayedMs = nowMs
            lastPriority = cue.priority
            if (cachedVibrator !== vibrator || cachedCaps == null) {
                cachedVibrator = vibrator
                cachedCaps = probeCaps(vibrator)
            }
            cachedCaps!!
        }

        val effect = buildEffect(cue, caps) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = touchVibrationAttributes as VibrationAttributes
                vibrator.vibrate(effect, attrs)
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(effect, touchAudioAttributes)
            }
        }
    }

    private fun buildEffect(cue: HapticCue, caps: HapticCaps): VibrationEffect? {
        // Tier 1: Android 11+/12+ linear-motor primitive compositions
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && caps.supportedPrimitives.isNotEmpty()) {
            composePrimitiveEffect(cue, caps.supportedPrimitives)?.let { return it }
        }

        // Tier 2: Expressive multi-beat cues preserve cadence via short amplitude-modulated waveforms
        if (cue.isMultiBeat && caps.hasAmplitudeControl) {
            return VibrationEffect.createWaveform(
                cue.waveform.timingsMs,
                cue.waveform.amplitudes,
                -1,
            )
        }

        // Skip ultra-light press cues on motors without primitives or amplitude control to avoid mushy buzz
        if (cue == HapticCue.PRESS && !caps.hasAmplitudeControl) {
            return null
        }

        // Single-beat cues on Android 10+ prefer OEM-calibrated predefined effects
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cue != HapticCue.PRESS) {
            val predefined = when (cue) {
                HapticCue.DETENT,
                HapticCue.EDGE_BUMP,
                HapticCue.TICK,
                -> VibrationEffect.EFFECT_TICK
                HapticCue.SELECT,
                HapticCue.TOGGLE_ON,
                HapticCue.TOGGLE_OFF,
                HapticCue.CONFIRM,
                -> VibrationEffect.EFFECT_CLICK
                HapticCue.DESTRUCTIVE,
                HapticCue.ERROR,
                -> VibrationEffect.EFFECT_HEAVY_CLICK
                HapticCue.SUCCESS -> VibrationEffect.EFFECT_DOUBLE_CLICK
                HapticCue.PRESS -> VibrationEffect.EFFECT_TICK
            }
            return VibrationEffect.createPredefined(predefined)
        }

        // Tier 3: API 26-29 short-pulse waveform fallback
        return if (caps.hasAmplitudeControl) {
            VibrationEffect.createWaveform(
                cue.waveform.timingsMs,
                cue.waveform.amplitudes,
                -1,
            )
        } else {
            VibrationEffect.createWaveform(cue.waveform.timingsMs, -1)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun composePrimitiveEffect(
        cue: HapticCue,
        supported: Set<PrimitiveKind>,
    ): VibrationEffect? {
        val composition = VibrationEffect.startComposition()
        var added = 0
        for (step in cue.primitives) {
            val resolved = resolvePrimitiveKind(step.primary, step.fallback, supported) ?: continue
            val primitiveId = toAndroidPrimitiveId(resolved) ?: continue
            val safeScale = step.scale.coerceIn(0.05f, 1.0f)
            val safeDelay = if (added == 0) 0 else step.delayMs.coerceAtLeast(0)
            composition.addPrimitive(primitiveId, safeScale, safeDelay)
            added++
        }
        return if (added > 0) composition.compose() else null
    }

    private fun resolvePrimitiveKind(
        primary: PrimitiveKind,
        fallback: PrimitiveKind,
        supported: Set<PrimitiveKind>,
    ): PrimitiveKind? = when {
        primary in supported -> primary
        fallback in supported -> fallback
        PrimitiveKind.CLICK in supported -> PrimitiveKind.CLICK
        PrimitiveKind.TICK in supported -> PrimitiveKind.TICK
        else -> null
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun toAndroidPrimitiveId(kind: PrimitiveKind): Int? = when (kind) {
        PrimitiveKind.CLICK -> VibrationEffect.Composition.PRIMITIVE_CLICK
        PrimitiveKind.TICK -> VibrationEffect.Composition.PRIMITIVE_TICK
        PrimitiveKind.QUICK_RISE -> VibrationEffect.Composition.PRIMITIVE_QUICK_RISE
        PrimitiveKind.QUICK_FALL -> VibrationEffect.Composition.PRIMITIVE_QUICK_FALL
        PrimitiveKind.THUD -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibrationEffect.Composition.PRIMITIVE_THUD
        } else {
            null
        }
        PrimitiveKind.LOW_TICK -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibrationEffect.Composition.PRIMITIVE_LOW_TICK
        } else {
            null
        }
    }

    private fun probeCaps(vibrator: Vibrator): HapticCaps {
        val hasAmplitude = runCatching { vibrator.hasAmplitudeControl() }.getOrDefault(false)
        val supported = mutableSetOf<PrimitiveKind>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val candidates = buildList {
                add(PrimitiveKind.CLICK to VibrationEffect.Composition.PRIMITIVE_CLICK)
                add(PrimitiveKind.TICK to VibrationEffect.Composition.PRIMITIVE_TICK)
                add(PrimitiveKind.QUICK_RISE to VibrationEffect.Composition.PRIMITIVE_QUICK_RISE)
                add(PrimitiveKind.QUICK_FALL to VibrationEffect.Composition.PRIMITIVE_QUICK_FALL)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    add(PrimitiveKind.THUD to VibrationEffect.Composition.PRIMITIVE_THUD)
                    add(PrimitiveKind.LOW_TICK to VibrationEffect.Composition.PRIMITIVE_LOW_TICK)
                }
            }
            val ids = IntArray(candidates.size) { candidates[it].second }
            val flags = runCatching { vibrator.arePrimitivesSupported(*ids) }.getOrNull()
            if (flags != null && flags.size == candidates.size) {
                for (i in candidates.indices) {
                    if (flags[i]) supported.add(candidates[i].first)
                }
            }
        }
        return HapticCaps(
            hasAmplitudeControl = hasAmplitude,
            supportedPrimitives = supported,
        )
    }

    private fun getVibrator(context: Context): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }
}
