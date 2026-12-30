package com.smsagent.dispatcher

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.smsagent.data.SmsAgentDatabase
import com.smsagent.data.SmsForwardStatus
import com.smsagent.data.SmsMessageDao
import com.smsagent.data.SmsMessageEntity
import com.smsagent.network.BarkForwardClient
import com.smsagent.network.BarkForwardResult
import com.smsagent.script.CustomScriptEngine
import com.smsagent.sms.IncomingSms
import com.smsagent.sms.SmsForwardMetadata
import com.smsagent.state.AgentStateStore
import com.smsagent.state.ErrorTranslator
import com.smsagent.state.EventLogStore
import com.smsagent.state.LogCodes
import com.smsagent.util.ProcessNameProvider
import com.smsagent.worker.SmsRetryWorker
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

object SmsDispatcher {

    data class RetryBatchOutcome(
        val total: Int,
        val successCount: Int,
        val skippedCount: Int,
        val failureCount: Int,
        val hasRetryableRemaining: Boolean,
    )

    private const val TAG = "SmsDispatcher"
    private const val DEDUP_WINDOW_MILLIS = 30_000L
    private const val WAKE_LOCK_TIMEOUT_MILLIS = 25_000L
    private const val RETRY_BATCH_SIZE = 50
    private const val MAX_AUTO_RETRY_ATTEMPTS = 5
    private const val MAX_AUTO_RETRY_AGE_MILLIS = 24L * 60L * 60L * 1000L

    private val NON_RETRYABLE_LOG_CODES = setOf(
        LogCodes.ERR_API_UNCONFIGURED,
        LogCodes.ERR_INVALID_URL,
        LogCodes.ERR_SCRIPT_EMPTY,
        LogCodes.ERR_HTTP_AUTH,
        LogCodes.ERR_HTTP_NOT_FOUND,
        LogCodes.ERR_HTTP_CLIENT,
        LogCodes.ERR_SCRIPT_RUNTIME,
        LogCodes.ERR_SCRIPT_TIMEOUT,
        LogCodes.ERR_SCRIPT_NO_ACTION,
        LogCodes.ERR_SCRIPT_BAD_RETURN,
        LogCodes.ERR_SCRIPT_HTTP_LIMIT,
        LogCodes.ERR_SCRIPT_BAD_REQUEST,
        LogCodes.ERR_SCRIPT_STACK_OVERFLOW,
        LogCodes.ERR_SCRIPT_UNKNOWN,
    )

    private val STORED_CODE_REGEX = Regex("^\\[([A-Z]\\d{3})]")

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sms-dispatcher").apply { isDaemon = false }
    }

    private val forwardListeners = CopyOnWriteArraySet<() -> Unit>()

    fun addForwardListener(listener: () -> Unit) {
        forwardListeners.add(listener)
    }

    fun removeForwardListener(listener: () -> Unit) {
        forwardListeners.remove(listener)
    }

    private fun notifyForwardListeners() {
        forwardListeners.forEach { listener ->
            runCatching { listener() }
        }
    }

    fun isRetryableLogCode(code: String): Boolean = code !in NON_RETRYABLE_LOG_CODES

    fun isRetryableStoredError(lastError: String?): Boolean {
        val code = STORED_CODE_REGEX.find(lastError.orEmpty())?.groupValues?.getOrNull(1)
            ?: return true
        return isRetryableLogCode(code)
    }

    fun hasAutoRetryableMessages(context: Context): Boolean {
        val appContext = context.applicationContext
        val minReceivedAt = System.currentTimeMillis() - MAX_AUTO_RETRY_AGE_MILLIS
        return runCatching {
            SmsAgentDatabase.get(appContext).smsMessageDao().getAutoRetryable(
                statuses = listOf(SmsForwardStatus.PENDING, SmsForwardStatus.FAILED),
                maxAttempts = MAX_AUTO_RETRY_ATTEMPTS,
                minReceivedAtMillis = minReceivedAt,
                limit = RETRY_BATCH_SIZE,
            ).any { isRetryableStoredError(it.lastError) }
        }.getOrDefault(false)
    }

    fun dispatch(
        context: Context,
        sms: IncomingSms,
        source: String,
        onComplete: (() -> Unit)? = null,
    ) {
        val appContext = context.applicationContext
        executor.execute {
            val traceId = AgentStateStore.nextDispatchTraceId(appContext)
            try {
                dispatchSync(appContext, sms, source, traceId)
            } catch (throwable: Throwable) {
                Log.e(TAG, "短信调度失败：${formatTraceLabel(traceId)} source=$source", throwable)
                EventLogStore.append(
                    appContext,
                    "失败",
                    LogCodes.ERR_DISPATCH,
                    "处理来自 ${sms.sender} 的消息时发生内部异常，未能完成转发",
                )
            } finally {
                onComplete?.invoke()
            }
        }
    }

    fun retryStoredMessageById(
        context: Context,
        rowId: Long,
        onComplete: (() -> Unit)? = null,
    ) {
        val appContext = context.applicationContext
        executor.execute {
            val traceId = AgentStateStore.nextDispatchTraceId(appContext)
            try {
                val dao = SmsAgentDatabase.get(appContext).smsMessageDao()
                val entity = dao.getById(rowId) ?: return@execute
                forwardStoredMessage(
                    context = appContext,
                    dao = dao,
                    entity = entity,
                    source = SmsSource.MANUAL,
                    traceId = traceId,
                    scheduleAutoRetry = true,
                )
            } catch (throwable: Throwable) {
                Log.e(TAG, "按记录重发失败：${formatTraceLabel(traceId)} rowId=$rowId", throwable)
                EventLogStore.append(
                    appContext,
                    "失败",
                    LogCodes.ERR_DISPATCH,
                    "重发历史记录 #$rowId 时发生内部异常，未能完成转发",
                )
            } finally {
                onComplete?.invoke()
            }
        }
    }

    fun retryPendingMessages(context: Context, manual: Boolean = false): Int {
        return retryPendingMessagesDetailed(context, manual = manual).total
    }

    fun retryPendingMessagesDetailed(context: Context, manual: Boolean = false): RetryBatchOutcome {
        val appContext = context.applicationContext
        return executor.submit<RetryBatchOutcome> {
            retryPendingMessagesSync(appContext, manual = manual)
        }.get()
    }

    private fun retryPendingMessagesSync(appContext: Context, manual: Boolean): RetryBatchOutcome {
        val dao = SmsAgentDatabase.get(appContext).smsMessageDao()
        val statuses = listOf(SmsForwardStatus.PENDING, SmsForwardStatus.FAILED)
        val messages = if (manual) {
            dao.getByStatuses(
                statuses = statuses,
                limit = RETRY_BATCH_SIZE,
            )
        } else {
            val minReceivedAt = System.currentTimeMillis() - MAX_AUTO_RETRY_AGE_MILLIS
            dao.getAutoRetryable(
                statuses = statuses,
                maxAttempts = MAX_AUTO_RETRY_ATTEMPTS,
                minReceivedAtMillis = minReceivedAt,
                limit = RETRY_BATCH_SIZE,
            ).filter { isRetryableStoredError(it.lastError) }
        }
        if (messages.isEmpty()) {
            return RetryBatchOutcome(
                total = 0,
                successCount = 0,
                skippedCount = 0,
                failureCount = 0,
                hasRetryableRemaining = false,
            )
        }

        var successCount = 0
        var skippedCount = 0
        var failureCount = 0
        messages.forEach { entity ->
            val traceId = AgentStateStore.nextDispatchTraceId(appContext)
            EventLogStore.append(
                appContext,
                "补发",
                LogCodes.RETRY_ATTEMPT,
                "正在第 ${entity.attemptCount + 1} 次补发来自 ${entity.sender} 的${entityTypeLabel(entity.source)}",
            )
            val result = forwardStoredMessage(
                context = appContext,
                dao = dao,
                entity = entity,
                source = SmsSource.RETRY_WORKER,
                traceId = traceId,
                scheduleAutoRetry = false,
            )
            when {
                result.skipped -> skippedCount += 1
                result.successful -> successCount += 1
                else -> failureCount += 1
            }
        }

        val summary = buildString {
            append("补发完成：共 ${messages.size} 条，成功 $successCount 条")
            if (skippedCount > 0) append("，已忽略 $skippedCount 条")
            if (failureCount > 0) append("，仍未送达 $failureCount 条")
        }
        EventLogStore.append(
            appContext,
            "补发",
            LogCodes.RETRY_DONE,
            summary,
        )
        val hasRetryableRemaining = if (!manual && failureCount > 0) {
            hasAutoRetryableMessages(appContext)
        } else {
            false
        }
        return RetryBatchOutcome(
            total = messages.size,
            successCount = successCount,
            skippedCount = skippedCount,
            failureCount = failureCount,
            hasRetryableRemaining = hasRetryableRemaining,
        )
    }

    private fun dispatchSync(context: Context, sms: IncomingSms, source: String, traceId: Long) {
        val db = SmsAgentDatabase.get(context)
        val dao = db.smsMessageDao()
        val currentTimeMillis = System.currentTimeMillis()

        AgentStateStore.saveLastTriggerTime(context, sms.receivedAtMillis)

        // 1. 如果是来自内容观测者 ContentObserver (带有 systemSmsId)；手动转发直接执行
        if (sms.systemSmsId != null && source != SmsSource.MANUAL) {
            if (AgentStateStore.isSmsIgnored(context, sms.systemSmsId)) {
                EventLogStore.append(
                    context,
                    "去重",
                    LogCodes.FORWARD_DEDUP,
                    "来自 ${sms.sender} 的短信已手动忽略，跳过发送",
                )
                return
            }
            val existingBySystemId = dao.getBySystemSmsId(sms.systemSmsId)
            if (existingBySystemId != null) {
                if (existingBySystemId.status == SmsForwardStatus.SENT ||
                    existingBySystemId.status == SmsForwardStatus.SKIPPED
                ) {
                    EventLogStore.append(
                        context,
                        "去重",
                        LogCodes.FORWARD_DEDUP,
                        "来自 ${sms.sender} 的短信已处理过（${ErrorTranslator.statusLabel(existingBySystemId.status)}），跳过重复发送",
                    )
                    return
                } else {
                    EventLogStore.append(
                        context,
                        "补发",
                        LogCodes.RETRY_UNFINISHED,
                        "检测到来自 ${sms.sender} 的短信此前未送达，正在重新发送",
                    )
                    forwardStoredMessage(context, dao, existingBySystemId, source, traceId, originalSms = sms)
                    return
                }
            }

            // 查最近 1 分钟内的记录做智能匹配，看 Broadcast 是否已经处理过并入库了
            val recentMessages = dao.getRecentMessages(currentTimeMillis - 60_000L)
            val matchedEntity = findMatchedMessage(sms, recentMessages)
            if (matchedEntity != null) {
                // 将当时没有绑定系统 ID 的记录进行绑定
                dao.updateSystemSmsId(matchedEntity.id, sms.systemSmsId, currentTimeMillis)

                if (matchedEntity.status == SmsForwardStatus.SENT ||
                    matchedEntity.status == SmsForwardStatus.SKIPPED
                ) {
                    EventLogStore.append(
                        context,
                        "去重",
                        LogCodes.FORWARD_DEDUP,
                        "来自 ${sms.sender} 的短信已处理过（${ErrorTranslator.statusLabel(matchedEntity.status)}），跳过重复发送",
                    )
                    return
                } else {
                    EventLogStore.append(
                        context,
                        "补发",
                        LogCodes.RETRY_UNFINISHED,
                        "检测到来自 ${sms.sender} 的短信此前未送达，正在重新发送",
                    )
                    val updatedEntity = matchedEntity.copy(systemSmsId = sms.systemSmsId, updatedAtMillis = currentTimeMillis)
                    forwardStoredMessage(context, dao, updatedEntity, source, traceId, originalSms = sms)
                    return
                }
            }

            // 数据库没有任何匹配记录，说明是全新短信，入库并推送
            insertAndForward(context, dao, sms, source, traceId, currentTimeMillis)
            return
        }

        // 2. 如果是广播 / 应用通知做 30s 去重；手动发送 (MANUAL) 直接执行以支持测试与主动重发
        if (source != SmsSource.MANUAL) {
            val recentMessages = dao.getRecentMessages(currentTimeMillis - DEDUP_WINDOW_MILLIS)
            val matchedEntity = findMatchedMessage(sms, recentMessages)
            if (matchedEntity != null) {
                val typeLabel = if (sms.isNotification) "应用通知" else "短信"
                if (matchedEntity.status == SmsForwardStatus.SENT ||
                    matchedEntity.status == SmsForwardStatus.SKIPPED
                ) {
                    EventLogStore.append(
                        context,
                        "去重",
                        LogCodes.FORWARD_DEDUP,
                        "来自 ${sms.sender} 的${typeLabel}刚刚已处理过（${ErrorTranslator.statusLabel(matchedEntity.status)}），跳过重复发送",
                    )
                } else {
                    EventLogStore.append(
                        context,
                        "补发",
                        LogCodes.RETRY_UNFINISHED,
                        "检测到来自 ${sms.sender} 的${typeLabel}此前未送达，正在重新发送",
                    )
                    forwardStoredMessage(context, dao, matchedEntity, source, traceId, originalSms = sms)
                }
                return
            }
        }

        // 全新消息入库并推送
        insertAndForward(context, dao, sms, source, traceId, currentTimeMillis)
    }

    private fun insertAndForward(
        context: Context,
        dao: SmsMessageDao,
        sms: IncomingSms,
        source: String,
        traceId: Long,
        currentTimeMillis: Long,
    ) {
        val messageHash = (sms.sender + sms.body).hashCode()
        val entity = SmsMessageEntity(
            systemSmsId = sms.systemSmsId,
            sender = sms.sender,
            body = sms.body,
            receivedAtMillis = sms.receivedAtMillis,
            messageHash = messageHash,
            source = source,
            status = SmsForwardStatus.PENDING,
            createdAtMillis = currentTimeMillis,
            updatedAtMillis = currentTimeMillis,
            simSlot = sms.simSlot,
            appPackage = sms.appPackage,
        )
        val id = dao.insert(entity)
        val storedMessage = entity.copy(id = id)

        forwardStoredMessage(
            context = context,
            dao = dao,
            entity = storedMessage,
            source = source,
            traceId = traceId,
            originalSms = sms,
        )
    }

    internal fun findMatchedMessage(sms: IncomingSms, recentMessages: List<SmsMessageEntity>): SmsMessageEntity? {
        if (recentMessages.isEmpty()) return null

        return recentMessages.firstOrNull { msg ->
            // 1. 如果正文忽略空格后完全相同，或同一发件人且较短正文足够长时存在包含关系（避免空串/短词误去重）
            val cleanSmsBody = sms.body.replace("\\s".toRegex(), "").lowercase()
            val cleanMsgBody = msg.body.replace("\\s".toRegex(), "").lowercase()
            if (cleanSmsBody.isNotEmpty() && cleanMsgBody.isNotEmpty()) {
                if (cleanSmsBody == cleanMsgBody) {
                    return@firstOrNull true
                }
                val minLen = minOf(cleanSmsBody.length, cleanMsgBody.length)
                if (minLen >= 10 &&
                    isSameSender(sms.sender, msg.sender) &&
                    (cleanSmsBody.contains(cleanMsgBody) || cleanMsgBody.contains(cleanSmsBody))
                ) {
                    return@firstOrNull true
                }
            }

            // 3. 如果发件人相似，且内容高度一致
            if (isSameSender(sms.sender, msg.sender)) {
                if (Math.abs(cleanSmsBody.length - cleanMsgBody.length) < 20) {
                    val commonPrefixLen = cleanSmsBody.commonPrefixWith(cleanMsgBody).length
                    if (commonPrefixLen > 10 && commonPrefixLen > cleanSmsBody.length * 0.7) {
                        return@firstOrNull true
                    }
                }
            }

            false
        }
    }

    internal fun isSameSender(sender1: String, sender2: String): Boolean {
        if (sender1 == sender2) return true
        val clean1 = sender1.removePrefix("+86").replace("\\D".toRegex(), "")
        val clean2 = sender2.removePrefix("+86").replace("\\D".toRegex(), "")
        if (clean1.isNotBlank() && clean2.isNotBlank() && clean1 == clean2) return true
        return false
    }

    private fun entityTypeLabel(source: String): String {
        return if (source == SmsSource.NOTIFICATION) "应用通知" else "短信"
    }

    private fun forwardStoredMessage(
        context: Context,
        dao: SmsMessageDao,
        entity: SmsMessageEntity,
        source: String,
        traceId: Long,
        originalSms: IncomingSms? = null,
        scheduleAutoRetry: Boolean = true,
    ): BarkForwardResult {
        val sms = originalSms ?: if (entity.source == SmsSource.NOTIFICATION) {
            IncomingSms.fromNotification(
                appPackage = entity.appPackage.orEmpty(),
                appName = entity.sender,
                body = entity.body,
                receivedAtMillis = entity.receivedAtMillis,
            )
        } else {
            IncomingSms.fromRaw(
                sender = entity.sender,
                body = entity.body,
                receivedAtMillis = entity.receivedAtMillis,
                systemSmsId = entity.systemSmsId,
                simSlot = entity.simSlot,
            )
        }
        val tagLabel = if (sms.isNotification) "通知" else "短信"
        val nounLabel = if (sms.isNotification) "应用通知" else "短信"
        val useScript = AgentStateStore.isCustomScriptEnabled(context)
        val modeLabel = if (useScript) "自定义脚本" else "Webhook 模板"
        val sourceLabel = ErrorTranslator.sourceLabel(source)
        EventLogStore.append(
            context,
            tagLabel,
            LogCodes.SMS_RECEIVED,
            "收到来自 ${sms.sender} 的${nounLabel}（$sourceLabel），准备通过 $modeLabel 转发",
        )

        val result = if (useScript) {
            val script = AgentStateStore.getCustomScript(context)
            val apiUrl = AgentStateStore.getRemoteApiTemplate(context)
            if (script.isBlank()) {
                BarkForwardResult(
                    successful = false,
                    message = "尚未编写自定义脚本，请前往配置页编辑并保存",
                    durationMillis = 0L,
                    logCode = LogCodes.ERR_SCRIPT_EMPTY,
                )
            } else {
                val scriptResult = runWithWakeLock(context) {
                    CustomScriptEngine.execute(
                        script = script,
                        sms = sms,
                        source = source,
                        configuredApiUrl = apiUrl,
                        dryRun = false,
                    )
                }
                scriptResult.logs.take(10).forEach { line ->
                    EventLogStore.append(
                        context,
                        "脚本",
                        LogCodes.SCRIPT_LOG,
                        "脚本输出（来自 ${sms.sender}）：$line",
                    )
                }
                scriptResult.toForwardResult()
            }
        } else {
            val remoteApiTemplate = AgentStateStore.getRemoteApiTemplate(context)
            val metadata = SmsForwardMetadata(
                traceId = traceId,
                receivedAtMillis = sms.receivedAtMillis,
                pid = android.os.Process.myPid(),
                processName = ProcessNameProvider.getProcessName(context),
            )
            if (remoteApiTemplate.isBlank()) {
                BarkForwardResult(
                    successful = false,
                    message = "尚未配置 Webhook 转发地址，请前往配置页填写并保存",
                    durationMillis = 0L,
                    logCode = LogCodes.ERR_API_UNCONFIGURED,
                )
            } else {
                runWithWakeLock(context) {
                    BarkForwardClient.forwardSmsSync(
                        remoteApiTemplate = remoteApiTemplate,
                        sms = sms,
                        metadata = metadata,
                    )
                }
            }
        }

        val nextStatus = when {
            result.skipped -> SmsForwardStatus.SKIPPED
            result.successful -> SmsForwardStatus.SENT
            else -> SmsForwardStatus.FAILED
        }
        val dbError = when {
            result.successful -> null
            result.skipped -> result.message
            else -> "[${result.logCode}] ${result.message}"
        }
        val nextAttemptCount = entity.attemptCount + 1
        val now = System.currentTimeMillis()
        dao.updateForwardState(
            id = entity.id,
            status = nextStatus,
            lastError = dbError,
            attemptIncrement = 1,
            updatedAtMillis = now,
        )

        AgentStateStore.saveLastForwardResult(context, result.displayText())
        when {
            result.skipped -> EventLogStore.append(
                context,
                "已忽略",
                LogCodes.FORWARD_SKIPPED,
                "来自 ${entity.sender} 的${nounLabel}已被脚本忽略：${result.message}（耗时 ${result.durationMillis}ms）",
            )
            result.successful -> EventLogStore.append(
                context,
                "成功",
                LogCodes.FORWARD_SUCCESS,
                "来自 ${entity.sender} 的${nounLabel}转发成功（$modeLabel，${result.message}，耗时 ${result.durationMillis}ms）",
            )
            else -> EventLogStore.append(
                context,
                "失败",
                result.logCode,
                "来自 ${entity.sender} 的${nounLabel}转发失败（$modeLabel，耗时 ${result.durationMillis}ms）：${result.message}",
            )
        }

        if (
            scheduleAutoRetry &&
            !result.successful &&
            !result.skipped &&
            isRetryableLogCode(result.logCode) &&
            nextAttemptCount < MAX_AUTO_RETRY_ATTEMPTS &&
            (now - entity.receivedAtMillis) < MAX_AUTO_RETRY_AGE_MILLIS &&
            AgentStateStore.isForwardingConfigured(context)
        ) {
            SmsRetryWorker.enqueueOnConnected(
                context,
                initialDelaySeconds = SmsRetryWorker.INITIAL_RETRY_DELAY_SECONDS,
            )
        }

        notifyForwardListeners()
        return result
    }

    private fun <T> runWithWakeLock(context: Context, block: () -> T): T {
        val powerManager = context.getSystemService(PowerManager::class.java)
            ?: return block()
        val wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "SmsAgent:ForwardSms",
        )

        return try {
            wakeLock.acquire(WAKE_LOCK_TIMEOUT_MILLIS)
            block()
        } finally {
            if (wakeLock.isHeld) {
                runCatching { wakeLock.release() }
            }
        }
    }

    private fun formatTraceLabel(traceId: Long): String {
        return String.format(Locale.US, "转发#%05d", traceId)
    }
}
