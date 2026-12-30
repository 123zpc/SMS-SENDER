package com.smsagent.worker

import android.content.Context
import android.util.Log
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.smsagent.data.SmsAgentDatabase
import com.smsagent.data.SmsForwardStatus
import com.smsagent.dispatcher.SmsSource
import com.smsagent.keepalive.KeepAliveService
import com.smsagent.observer.SmsObserver
import com.smsagent.state.AgentStateStore
import com.smsagent.state.EventLogStore
import com.smsagent.state.LogCodes
import java.util.concurrent.TimeUnit

/**
 * 低功耗周期保活看门狗：按需恢复前台服务、补查漏掉的新短信、检查待补发记录并定期清理历史记录。
 */
class KeepAliveWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : Worker(appContext, workerParams) {

    override fun doWork(): Result {
        return try {
            if (!KeepAliveService.isRunning()) {
                KeepAliveService.start(applicationContext, quietIfRestricted = true)
            }
            if (AgentStateStore.isForwardingConfigured(applicationContext)) {
                val missed = SmsObserver.sweepMissedMessages(applicationContext)
                if (missed > 0) {
                    EventLogStore.append(
                        applicationContext,
                        "监听",
                        LogCodes.SVC_WATCHDOG_FOUND,
                        "定时巡检发现 $missed 条遗漏的新短信，已提交转发",
                    )
                }
                SmsRetryWorker.enqueueIfPending(applicationContext)
            }
            pruneOldMessagesIfDue(applicationContext)
            Result.success()
        } catch (throwable: Throwable) {
            Log.e(TAG, "KeepAlive watchdog failed", throwable)
            EventLogStore.append(
                applicationContext,
                "失败",
                LogCodes.ERR_WATCHDOG,
                "定时保活巡检执行失败，稍后将自动重试",
            )
            Result.retry()
        }
    }

    private fun pruneOldMessagesIfDue(context: Context) {
        val now = System.currentTimeMillis()
        val lastPruned = AgentStateStore.getLastDbPruneTime(context)
        if (lastPruned > 0L && (now - lastPruned) < PRUNE_INTERVAL_MILLIS) {
            return
        }
        runCatching {
            val dao = SmsAgentDatabase.get(context).smsMessageDao()
            val deletedNotifications = dao.deleteOldBySource(
                source = SmsSource.NOTIFICATION,
                olderThanMillis = now - NOTIFICATION_RETENTION_MILLIS,
            )
            val deletedUnlinked = dao.deleteOldUnlinkedByStatuses(
                statuses = listOf(
                    SmsForwardStatus.SENT,
                    SmsForwardStatus.SKIPPED,
                    SmsForwardStatus.FAILED,
                ),
                olderThanMillis = now - UNLINKED_RECORD_RETENTION_MILLIS,
            )
            AgentStateStore.saveLastDbPruneTime(context, now)
            if (deletedNotifications > 0 || deletedUnlinked > 0) {
                Log.i(
                    TAG,
                    "Pruned old records: notifications=$deletedNotifications, unlinked=$deletedUnlinked",
                )
            }
        }.onFailure { throwable ->
            Log.w(TAG, "Prune old records failed", throwable)
        }
    }

    companion object {
        private const val TAG = "KeepAliveWorker"
        private const val UNIQUE_WORK_NAME = "sms_agent_keep_alive_watchdog"
        private const val RECOVERY_WORK_NAME = "sms_agent_keep_alive_recovery"
        private const val INTERVAL_MINUTES = 30L
        private const val FLEX_INTERVAL_MINUTES = 10L
        private const val PRUNE_INTERVAL_MILLIS = 24L * 60L * 60L * 1000L
        private const val NOTIFICATION_RETENTION_MILLIS = 90L * 24L * 60L * 60L * 1000L
        private const val UNLINKED_RECORD_RETENTION_MILLIS = 180L * 24L * 60L * 60L * 1000L

        fun schedule(context: Context) {
            runCatching {
                val request = PeriodicWorkRequest.Builder(
                    KeepAliveWorker::class.java,
                    INTERVAL_MINUTES,
                    TimeUnit.MINUTES,
                    FLEX_INTERVAL_MINUTES,
                    TimeUnit.MINUTES,
                ).build()
                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request,
                )
            }.onFailure { throwable ->
                Log.w(TAG, "Schedule keep alive worker failed", throwable)
            }
        }

        fun scheduleImmediateRecovery(context: Context, delaySeconds: Long = 2L) {
            runCatching {
                val request = OneTimeWorkRequest.Builder(KeepAliveWorker::class.java)
                    .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    RECOVERY_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    request,
                )
            }.onFailure { throwable ->
                Log.w(TAG, "Schedule immediate keep alive recovery failed", throwable)
            }
        }
    }
}
