package com.smsagent.sms

import android.telephony.SmsMessage

data class IncomingSms(
    val sender: String,
    val body: String,
    val receivedAtMillis: Long,
    val systemSmsId: Long? = null,
    val simSlot: Int? = null,
    val eventType: String = TYPE_SMS,
    val appPackage: String? = null,
    val appName: String? = null,
) {
    val simLabel: String
        get() = SimSlotHelper.formatLabel(simSlot)

    val isNotification: Boolean
        get() = eventType == TYPE_NOTIFICATION

    val title: String
        get() = if (isNotification) {
            "应用通知 · ${appName?.ifBlank { sender } ?: sender}"
        } else {
            "短信来自 $sender"
        }

    companion object {
        const val TYPE_SMS = "sms"
        const val TYPE_NOTIFICATION = "notification"

        fun fromMessages(
            messages: Array<out SmsMessage>,
            receivedAtMillis: Long,
            simSlot: Int? = null,
        ): IncomingSms {
            if (messages.isEmpty()) {
                return IncomingSms(
                    sender = UNKNOWN_SENDER,
                    body = "",
                    receivedAtMillis = receivedAtMillis,
                    simSlot = simSlot,
                )
            }
            val firstMessage = messages.firstOrNull()
            val sender = firstMessage?.displayOriginatingAddress
                ?: firstMessage?.originatingAddress
                ?: UNKNOWN_SENDER
            val body = messages.joinToString(separator = "") { message ->
                message.displayMessageBody ?: message.messageBody.orEmpty()
            }

            return IncomingSms(
                sender = sender.ifBlank { UNKNOWN_SENDER },
                body = body,
                receivedAtMillis = receivedAtMillis,
                simSlot = simSlot,
            )
        }

        fun fromRaw(
            sender: String?,
            body: String?,
            receivedAtMillis: Long,
            systemSmsId: Long? = null,
            simSlot: Int? = null,
        ): IncomingSms {
            return IncomingSms(
                sender = sender?.takeIf { it.isNotBlank() } ?: UNKNOWN_SENDER,
                body = body.orEmpty(),
                receivedAtMillis = receivedAtMillis,
                systemSmsId = systemSmsId,
                simSlot = simSlot,
            )
        }

        fun fromNotification(
            appPackage: String,
            appName: String,
            body: String,
            receivedAtMillis: Long,
        ): IncomingSms {
            val label = appName.ifBlank { appPackage }
            return IncomingSms(
                sender = label,
                body = body,
                receivedAtMillis = receivedAtMillis,
                eventType = TYPE_NOTIFICATION,
                appPackage = appPackage,
                appName = label,
            )
        }

        private const val UNKNOWN_SENDER = "未知号码"
    }
}
