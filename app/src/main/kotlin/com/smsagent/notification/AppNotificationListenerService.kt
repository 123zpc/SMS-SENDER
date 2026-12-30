package com.smsagent.notification

import android.app.Notification
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.smsagent.dispatcher.SmsDispatcher
import com.smsagent.dispatcher.SmsSource
import com.smsagent.sms.IncomingSms
import com.smsagent.state.AgentStateStore

/**
 * Listens for posted notifications from user-selected apps and dispatches them
 * through the same forwarding pipeline as incoming SMS messages.
 */
class AppNotificationListenerService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val appContext = applicationContext
        if (!AgentStateStore.isNotificationForwardEnabled(appContext)) return
        if (!AgentStateStore.isForwardingConfigured(appContext)) return

        val pkg = sbn.packageName ?: return
        if (pkg == appContext.packageName || pkg == "android" || pkg == "com.android.systemui") return

        val allowed = AgentStateStore.getNotificationAllowedPackages(appContext)
        if (pkg !in allowed) return

        val notification = sbn.notification ?: return
        val flags = notification.flags
        if (
            (flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            (flags and Notification.FLAG_FOREGROUND_SERVICE) != 0 ||
            (flags and Notification.FLAG_GROUP_SUMMARY) != 0
        ) {
            return
        }

        val extras = notification.extras ?: return
        val appName = resolveAppName(appContext, pkg)
        val body = NotificationContentExtractor.composeBody(
            NotificationContentExtractor.RawFields(
                appName = appName,
                title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
                bigTitle = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString().orEmpty(),
                subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty(),
                text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
                bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty(),
                textLines = extractTextLines(extras),
                messages = extractMessages(extras),
                summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString().orEmpty(),
                tickerText = notification.tickerText?.toString().orEmpty(),
            ),
        )
        if (body.isBlank()) return

        val dedupKey = "$pkg|${sbn.key}"
        val signature = body.hashCode()
        val now = System.currentTimeMillis()
        if (isDuplicateNotification(dedupKey, signature, now)) {
            return
        }

        val event = IncomingSms.fromNotification(
            appPackage = pkg,
            appName = appName,
            body = body,
            receivedAtMillis = sbn.postTime.takeIf { it > 0L } ?: now,
        )
        SmsDispatcher.dispatch(appContext, event, SmsSource.NOTIFICATION)
    }

    private fun resolveAppName(context: Context, packageName: String): String {
        return runCatching {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString().ifBlank { packageName }
        }.getOrDefault(packageName)
    }

    private fun extractTextLines(extras: Bundle): List<String> {
        return runCatching {
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.mapNotNull { it?.toString()?.trim()?.takeIf { line -> line.isNotEmpty() } }
                .orEmpty()
        }.getOrDefault(emptyList())
    }

    @Suppress("DEPRECATION")
    private fun extractMessages(extras: Bundle): List<String> {
        return runCatching {
            val raw = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList()
            raw.mapNotNull { item ->
                val bundle = item as? Bundle ?: return@mapNotNull null
                val msgText = bundle.getCharSequence("text")?.toString()?.trim().orEmpty()
                if (msgText.isEmpty()) return@mapNotNull null
                val senderName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    bundle.getParcelable<Person>("sender_person")?.name?.toString()?.trim().orEmpty()
                } else {
                    ""
                }.ifBlank {
                    bundle.getCharSequence("sender")?.toString()?.trim().orEmpty()
                }
                if (senderName.isNotEmpty() && !msgText.startsWith("$senderName:")) {
                    "$senderName: $msgText"
                } else {
                    msgText
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val DEDUP_WINDOW_MILLIS = 15_000L
        private const val MAX_DEDUP_ENTRIES = 128

        private data class RecentEntry(
            val signature: Int,
            val seenAtMillis: Long,
        )

        private val recentNotifications = object : LinkedHashMap<String, RecentEntry>(64, 0.75f, true) {}

        private fun isDuplicateNotification(key: String, signature: Int, nowMillis: Long): Boolean {
            synchronized(recentNotifications) {
                val prev = recentNotifications[key]
                if (prev != null &&
                    prev.signature == signature &&
                    (nowMillis - prev.seenAtMillis) < DEDUP_WINDOW_MILLIS
                ) {
                    return true
                }
                recentNotifications[key] = RecentEntry(signature, nowMillis)
                if (recentNotifications.size > MAX_DEDUP_ENTRIES) {
                    val iterator = recentNotifications.entries.iterator()
                    while (recentNotifications.size > MAX_DEDUP_ENTRIES && iterator.hasNext()) {
                        iterator.next()
                        iterator.remove()
                    }
                }
                return false
            }
        }

        fun isNotificationAccessGranted(context: Context): Boolean {
            val expected = ComponentName(context, AppNotificationListenerService::class.java)
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ).orEmpty()
            return flat.split(':').any { item ->
                val component = ComponentName.unflattenFromString(item.trim())
                component == expected
            }
        }

        fun openNotificationAccessSettings(context: Context) {
            val opened = runCatching {
                val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (!opened) {
                runCatching {
                    val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:${context.packageName}")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(fallback)
                }
            }
        }
    }
}
