package com.smsagent.ui

import android.widget.TextView
import androidx.core.content.ContextCompat
import com.smsagent.R

object AuroraBadges {

    enum class Tone {
        SUCCESS,
        WARN,
        DANGER,
        INFO,
        NEUTRAL,
    }

    fun apply(badge: TextView, text: CharSequence, tone: Tone) {
        val context = badge.context
        val (bgRes, textColorRes) = when (tone) {
            Tone.SUCCESS -> R.drawable.pill_emerald to R.color.aurora_emerald
            Tone.WARN -> R.drawable.status_pill_warn to R.color.aurora_amber
            Tone.DANGER -> R.drawable.pill_rose to R.color.aurora_rose
            Tone.INFO -> R.drawable.pill_glacier to R.color.aurora_accent_dark
            Tone.NEUTRAL -> R.drawable.segmented_track_bg to R.color.aurora_text_secondary
        }
        badge.text = text
        badge.setTextColor(ContextCompat.getColor(context, textColorRes))
        badge.setBackgroundResource(bgRes)
    }
}
