package com.smsagent.sms

import android.content.Intent
import android.os.Build
import android.telephony.SubscriptionManager

/**
 * Resolves 1-based SIM slot index (1 / 2) from SMS broadcast intents or subscription IDs
 * without requiring READ_PHONE_STATE permission.
 */
object SimSlotHelper {

    private val DIRECT_SLOT_KEYS = listOf(
        "android.telephony.extra.SLOT_INDEX",
        "slot",
        "simSlot",
        "phone",
        "com.android.phone.extra.slot",
    )

    private val SUBSCRIPTION_ID_KEYS = listOf(
        "subscription",
        "android.telephony.extra.SUBSCRIPTION_INDEX",
        "sim_id",
    )

    fun extractSimSlot(intent: Intent): Int? {
        val extras = intent.extras ?: return null
        for (key in DIRECT_SLOT_KEYS) {
            if (!extras.containsKey(key)) continue
            val slot = readIntExtra(intent, key) ?: continue
            if (slot in 0..3) {
                return slot + 1
            }
        }
        for (key in SUBSCRIPTION_ID_KEYS) {
            if (!extras.containsKey(key)) continue
            val subId = readIntExtra(intent, key) ?: continue
            if (subId >= 0) {
                val resolved = extractSimSlotFromSubId(subId)
                if (resolved != null) return resolved
            }
        }
        return null
    }

    fun extractSimSlotFromSubId(subId: Int): Int? {
        if (subId < 0) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val slotIndex = runCatching {
                SubscriptionManager.getSlotIndex(subId)
            }.getOrDefault(-1)
            if (slotIndex in 0..3) {
                return slotIndex + 1
            }
        }
        return null
    }

    fun formatLabel(simSlot: Int?): String {
        return if (simSlot != null && simSlot > 0) "卡$simSlot" else ""
    }

    private fun readIntExtra(intent: Intent, key: String): Int? {
        val value = intent.extras?.get(key) ?: return null
        return when (value) {
            is Int -> value
            is Long -> value.toInt()
            is Short -> value.toInt()
            is String -> value.toIntOrNull()
            else -> null
        }
    }
}
