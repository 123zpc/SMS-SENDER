package com.smsagent.worker

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.smsagent.dispatcher.SmsDispatcher
import com.smsagent.state.AgentStateStore
import com.smsagent.state.EventLogStore
import com.smsagent.state.LogCodes
import java.util.concurrent.TimeUnit

class SmsRetryWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : Worker(appContext, workerParams) {

    override fun doWork(): Result {
        return try {
            val outcome = SmsDispatcher.retryPendingMessagesDetailed(applicationContext, manual = false)
            Log.i(
                TAG,
                "Retry worker finished: total=${outcome.total}, ok=${outcome.successCount}, skipped=${outcome.skippedCount}, failed=${outcome.failureCount}, remaining=${outcome.hasRetryableRemaining}",
            )
            if (outcome.failureCount > 0 && outcome.hasRetryableRemaining && runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                Result.success()
            }
        } catch (throwable: Throwable) {
            Log.e(TAG, "Retry worker failed", throwable)
            EventLogStore.append(
                applicationContext,
                "失败",
                LogCodes.ERR_RETRY_WORKER,
                "后台补发任务执行异常，稍后将自动重试",
            )
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                Result.success()
            }
        }
    }

    companion object {
        private const val TAG = "SmsRetryWorker"
        private const val UNIQUE_WORK_NAME = "sms_retry_when_network_connected"
        private const val MAX_RETRY_ATTEMPTS = 4
        private const val INITIAL_BACKOFF_SECONDS = 30L
        const val INITIAL_RETRY_DELAY_SECONDS = 30L

        /**
         * 仅在存在可自动重试的待发送/失败记录且已配置转发时预约联网补发，避免空跑和无限重试。
         * 需在后台线程调用。
         */
        fun enqueueIfPending(context: Context) {
            val appContext = context.applicationContext
            if (!AgentStateStore.isForwardingConfigured(appContext)) return
            if (SmsDispatcher.hasAutoRetryableMessages(appContext)) {
                enqueueOnConnected(appContext, initialDelaySeconds = 0L)
            }
        }

        fun enqueueOnConnected(
            context: Context,
            initialDelaySeconds: Long = INITIAL_RETRY_DELAY_SECONDS,
        ) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val builder = OneTimeWorkRequest.Builder(SmsRetryWorker::class.java)
                .setConstraints(constraints)
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    INITIAL_BACKOFF_SECONDS,
                    TimeUnit.SECONDS,
                )
            if (initialDelaySeconds > 0L) {
                builder.setInitialDelay(initialDelaySeconds, TimeUnit.SECONDS)
            }

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                builder.build(),
            )
            EventLogStore.append(
                context,
                "补发",
                LogCodes.RETRY_SCHEDULED,
                "转发未成功，已预约在网络恢复后自动重发",
            )
        }
    }
}
