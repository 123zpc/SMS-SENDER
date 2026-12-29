package com.smsagent.notification

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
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
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val content = bigText.ifBlank { text }
        if (title.isBlank() && content.isBlank()) return

        val appName = resolveAppName(appContext, pkg)
        val body = when {
            title.isBlank() -> content
            content.isBlank() -> title
            title == appName || content.startsWith(title) -> content
            else -> "$title\n$content"
        }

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
