package com.smsagent.keepalive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.smsagent.state.ErrorTranslator
import com.smsagent.state.EventLogStore
import com.smsagent.state.LogCodes
import com.smsagent.worker.KeepAliveWorker
import com.smsagent.worker.SmsRetryWorker
import kotlin.concurrent.thread

/**
 * 开机自启与应用更新覆盖安装后自动恢复保活服务与看门狗任务。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        val appContext = context.applicationContext
        val pendingResult = goAsync()
        thread(name = "sms-boot-restore") {
            try {
                runCatching {
                    EventLogStore.append(
                        appContext,
                        "监听",
                        LogCodes.SVC_RESTORED,
                        "检测到${ErrorTranslator.bootActionLabel(action)}，正在恢复短信监听服务",
                    )
                    KeepAliveWorker.schedule(appContext)
                    KeepAliveService.start(appContext)
                    SmsRetryWorker.enqueueIfPending(appContext)
                }.onFailure { throwable ->
                    Log.e(TAG, "BootReceiver handling failed for $action", throwable)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        private const val TAG = "BootReceiver"
        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
        )
    }
}
