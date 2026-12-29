package com.smsagent.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import com.smsagent.ui.Haptics

/**
 * Unified clipboard helper with optional haptic feedback and toast confirmation.
 */
object ClipboardHelper {

    fun copy(
        context: Context,
        label: String,
        text: String,
        toastMessage: String? = null,
        haptic: Boolean = true,
    ) {
        if (haptic) Haptics.tick(context)
        val clipboard =
            context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        if (!toastMessage.isNullOrBlank()) {
            Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
        }
    }
}
