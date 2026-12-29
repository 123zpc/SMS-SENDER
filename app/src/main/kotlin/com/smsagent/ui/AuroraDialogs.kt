package com.smsagent.ui

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.smsagent.R

/**
 * Shared dialog styling helper matching the Aurora translucent card aesthetic.
 * Always call [style] AFTER [AlertDialog.show] so dialog buttons and title views exist.
 */
object AuroraDialogs {

    fun builder(context: Context): MaterialAlertDialogBuilder =
        MaterialAlertDialogBuilder(context)

    fun style(
        dialog: AlertDialog,
        context: Context,
        destructivePositive: Boolean = false,
    ): AlertDialog {
        dialog.window?.setBackgroundDrawableResource(R.drawable.aurora_dialog_bg)

        val mediumBold = Typeface.create("sans-serif-medium", Typeface.BOLD)
        val primaryText = ContextCompat.getColor(context, R.color.aurora_text_primary)
        val secondaryText = ContextCompat.getColor(context, R.color.aurora_text_secondary)
        val accentColor = ContextCompat.getColor(context, R.color.aurora_accent)
        val destructiveColor = ContextCompat.getColor(context, R.color.aurora_rose)

        dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
            typeface = mediumBold
            setTextColor(primaryText)
        }

        dialog.findViewById<TextView>(android.R.id.message)?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setLineSpacing(3f * context.resources.displayMetrics.density, 1f)
            setTextColor(secondaryText)
        }

        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = mediumBold
            setTextColor(if (destructivePositive) destructiveColor else accentColor)
        }

        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = mediumBold
            setTextColor(secondaryText)
        }

        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = mediumBold
            setTextColor(secondaryText)
        }

        return dialog
    }

    fun showInfo(context: Context, title: String, message: String) {
        val dialog = builder(context)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("知道了") { d, _ ->
                Haptics.tick(context)
                d.dismiss()
            }
            .show()
        style(dialog, context)
    }

    fun bindInfoButton(button: View, title: String, messageProvider: () -> String) {
        button.setOnClickListener {
            Haptics.tick(button.context)
            showInfo(button.context, title, messageProvider())
        }
        MotionUtils.attachPressSpring(button, pressedScale = 0.90f)
    }
}
