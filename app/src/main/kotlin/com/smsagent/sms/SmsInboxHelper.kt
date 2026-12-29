package com.smsagent.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import com.smsagent.state.AgentStateStore
import com.smsagent.state.EventLogStore
import com.smsagent.state.LogCodes
import kotlin.concurrent.thread

/**
 * Shared SMS inbox pointer helper so configuring Webhook template or custom script
 * aligns the observer watermark without re-forwarding historical messages.
 */
object SmsInboxHelper {

    fun syncLatestObservedSmsIdAsync(context: Context, onlyIfUnset: Boolean = false) {
        val appContext = context.applicationContext
        if (onlyIfUnset && AgentStateStore.getLastObservedSmsId(appContext) > 0L) return
        if (appContext.checkSelfPermission(Manifest.permission.READ_SMS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        thread(name = "sms-pointer-sync") {
            runCatching {
                val uri = Uri.parse("content://sms/inbox")
                appContext.contentResolver.query(uri, arrayOf("_id"), null, null, "date DESC")
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val latestId = cursor.getLong(cursor.getColumnIndexOrThrow("_id"))
                            AgentStateStore.saveLastObservedSmsId(appContext, latestId)
                            EventLogStore.append(
                                appContext,
                                "配置",
                                LogCodes.CFG_POINTER_SYNCED,
                                "已同步当前最新短信位置，后续只转发新收到的短信",
                            )
                        }
                    }
            }
        }
    }
}
