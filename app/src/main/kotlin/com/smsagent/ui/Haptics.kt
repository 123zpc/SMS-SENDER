package com.smsagent.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * 触感反馈：点按轻震、长按确认、转发成功 / 失败各有不同的震动。
 * 像多邻国那样，震动只做"确认感"，不抢戏：轻点一下、成功两下渐强、失败一下重震。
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

    /** 轻点：切 tab、选筛选、点芯片、勾选短信、按开关。 */
    fun tick(context: Context) {
        vibrateOnce(context, 12L, 90)
    }

    /** 长按确认：长按短信弹出全文。 */
    fun confirm(context: Context) {
        vibrateOnce(context, 25L, 140)
    }

    /** 转发成功：轻一下、再重一下，两下渐强。 */
    fun success(context: Context) {
        vibrateWaveform(
            context,
            longArrayOf(0L, 15L, 60L, 35L),
            intArrayOf(0, 120, 0, 180),
        )
    }

    /** 转发失败：一下重震。 */
    fun error(context: Context) {
        vibrateWaveform(
            context,
            longArrayOf(0L, 70L, 50L, 110L),
            intArrayOf(0, 200, 0, 220),
        )
    }

    private fun vibrateOnce(context: Context, millis: Long, amplitude: Int) {
        if (!isEnabled(context)) return
        val vibrator = getVibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        vibrator.vibrate(VibrationEffect.createOneShot(millis, amplitude))
    }

    private fun vibrateWaveform(context: Context, timings: LongArray, amplitudes: IntArray) {
        if (!isEnabled(context)) return
        val vibrator = getVibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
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
