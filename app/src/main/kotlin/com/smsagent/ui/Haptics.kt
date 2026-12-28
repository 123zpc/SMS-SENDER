package com.smsagent.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * 触感反馈：线性马达优先。
 *
 * 之前的问题：createOneShot 是固定振幅的平顶方波，马达一开一关硬生生地
 * 嗡一段——再好的线性马达也被调成十年前的诺基亚转子味。
 * 改法：Android 10+ 直接用系统预置效果（EFFECT_TICK / CLICK /
 * DOUBLE_CLICK / HEAVY_CLICK），这些是厂商按这台手机的线性马达标定过的，
 * 短促、有起落，像“哒”不像“嗡”。低版本用等价的短脉冲波形兜底，单个脉冲
 * 不超过 30ms，绝不用 100ms 以上的长震。
 * 可在关于页的开关里关掉，默认开启；手机没有马达时静默跳过。
 */
object Haptics {
    private const val PREFS_NAME = "sms_agent_haptics_prefs"
    private const val KEY_ENABLED = "haptics_enabled"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** 轻点：切 tab、选筛选、点芯片、勾选短信、按开关。一下微震。 */
    fun tick(context: Context) {
        play(context, ::tickEffect)
    }

    /** 长按确认：长按短信弹出全文。一下稍重的点按。 */
    fun confirm(context: Context) {
        play(context, ::clickEffect)
    }

    /** 转发成功：两下紧凑的轻点，第二下稍重。 */
    fun success(context: Context) {
        play(context, ::doubleClickEffect)
    }

    /** 转发失败：一下短促的重顿，不是长嗡。 */
    fun error(context: Context) {
        play(context, ::heavyClickEffect)
    }

    private fun tickEffect(): VibrationEffect =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
        } else {
            // 8ms 单脉冲：马达刚起振就停，读作“哒”。
            VibrationEffect.createWaveform(longArrayOf(0, 8), intArrayOf(0, 160), -1)
        }

    private fun clickEffect(): VibrationEffect =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
        } else {
            VibrationEffect.createWaveform(longArrayOf(0, 12), intArrayOf(0, 200), -1)
        }

    private fun doubleClickEffect(): VibrationEffect =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
        } else {
            // 两下 10ms/16ms 的轻点，间隔 18ms，第二下稍重。
            VibrationEffect.createWaveform(
                longArrayOf(0, 10, 18, 16),
                intArrayOf(0, 160, 0, 200),
                -1,
            )
        }

    private fun heavyClickEffect(): VibrationEffect =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
        } else {
            VibrationEffect.createWaveform(longArrayOf(0, 30), intArrayOf(0, 220), -1)
        }

    private fun play(context: Context, effect: () -> VibrationEffect) {
        if (!isEnabled(context)) return
        val vibrator = getVibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        vibrator.vibrate(effect())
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
