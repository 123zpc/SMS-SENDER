package com.smsagent.observer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.provider.Telephony
import android.util.Log
import com.smsagent.dispatcher.SmsDispatcher
import com.smsagent.dispatcher.SmsSource
import com.smsagent.sms.IncomingSms
import com.smsagent.sms.SimSlotHelper
import com.smsagent.state.AgentStateStore
import com.smsagent.state.EventLogStore
import com.smsagent.state.LogCodes

class SmsObserver private constructor(
    private val appContext: Context,
    private val handler: Handler,
    private val handlerThread: HandlerThread,
) : ContentObserver(handler) {

    @Volatile
    private var pendingTriggerUri: Uri? = null

    private val sweepRunnable = Runnable {
        val uri = pendingTriggerUri
        pendingTriggerUri = null
        processNewMessages(appContext, triggerUri = uri, seedIfZero = true)
    }

    override fun onChange(selfChange: Boolean) {
        handleChange(null)
    }

    override fun onChange(selfChange: Boolean, uri: Uri?) {
        handleChange(uri)
    }

    override fun onChange(selfChange: Boolean, uris: Collection<Uri>, flags: Int) {
        handleChange(uris.firstOrNull())
    }

    fun close() {
        handler.removeCallbacks(sweepRunnable)
        runCatching { appContext.contentResolver.unregisterContentObserver(this) }
        handlerThread.quitSafely()
    }

    private fun seedLatestMessageId() {
        val latestId = queryMessages(appContext, minIdExclusive = 0L, limit = 1).firstOrNull()?.id ?: return
        if (AgentStateStore.getLastObservedSmsId(appContext) == 0L) {
            AgentStateStore.saveLastObservedSmsId(appContext, latestId)
            EventLogStore.append(
                appContext,
                "监听",
                LogCodes.SVC_INBOX_SEEDED,
                "已记下当前最新短信位置，后续只转发新收到的短信",
            )
        }
    }

    private fun handleChange(uri: Uri?) {
        pendingTriggerUri = uri ?: pendingTriggerUri
        handler.removeCallbacks(sweepRunnable)
        handler.postDelayed(sweepRunnable, DEBOUNCE_DELAY_MILLIS)
    }

    private data class SmsProviderMessage(
        val id: Long,
        val sender: String?,
        val body: String?,
        val dateMillis: Long,
        val simSlot: Int?,
    )

    companion object {
        private const val TAG = "SmsObserver"
        private const val QUERY_LIMIT = 10
        private const val DEBOUNCE_DELAY_MILLIS = 500L

        private val BASE_PROJECTION = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
        )

        private val SMS_PROJECTION_WITH_SUB = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.SUBSCRIPTION_ID,
        )

        fun sweepMissedMessages(context: Context): Int {
            return processNewMessages(
                appContext = context.applicationContext,
                triggerUri = null,
                seedIfZero = false,
            )
        }

        private fun processNewMessages(
            appContext: Context,
            triggerUri: Uri?,
            seedIfZero: Boolean,
        ): Int {
            if (!hasReadSmsPermission(appContext)) {
                if (triggerUri != null) {
                    EventLogStore.append(
                        appContext,
                        "权限",
                        LogCodes.ERR_NO_READ_SMS_PERM,
                        "缺少读取短信权限，无法监控收件箱",
                    )
                }
                return 0
            }

            var lastSeenId = AgentStateStore.getLastObservedSmsId(appContext)
            val messages = queryMessages(
                appContext = appContext,
                minIdExclusive = lastSeenId,
                limit = QUERY_LIMIT,
            )
            if (messages.isEmpty()) {
                return 0
            }

            val latestId = messages.maxOf { it.id }
            if (lastSeenId == 0L) {
                if (!seedIfZero) {
                    AgentStateStore.saveLastObservedSmsId(appContext, latestId)
                    return 0
                }
                // 新安装或授权延迟未初始化时仅处理最新一条，防止历史短信被批量刷发
                lastSeenId = latestId - 1
                AgentStateStore.saveLastObservedSmsId(appContext, latestId)
                EventLogStore.append(
                    appContext,
                    "监听",
                    LogCodes.SVC_INBOX_CALIBRATED,
                    "首次启用收件箱监控，已自动对齐最新位置（避免重复发送旧短信）",
                )
            }

            val newMessages = messages
                .filter { it.id > lastSeenId }
                .sortedBy { it.dateMillis }

            if (newMessages.isEmpty()) {
                return 0
            }

            val nextCursor = maxOf(lastSeenId, latestId)
            AgentStateStore.saveLastObservedSmsId(appContext, nextCursor)
            val way = if (triggerUri != null) "收到系统变动提醒" else "定时巡检补查"
            EventLogStore.append(
                appContext,
                "短信",
                LogCodes.SMS_INBOX_FOUND,
                "收件箱发现 ${newMessages.size} 条新短信（$way），准备处理",
            )

            newMessages.forEach { providerMessage ->
                val incomingSms = IncomingSms.fromRaw(
                    sender = providerMessage.sender,
                    body = providerMessage.body,
                    receivedAtMillis = providerMessage.dateMillis,
                    systemSmsId = providerMessage.id,
                    simSlot = providerMessage.simSlot,
                )
                SmsDispatcher.dispatch(
                    context = appContext,
                    sms = incomingSms,
                    source = SmsSource.CONTENT_OBSERVER,
                )
            }
            return newMessages.size
        }

        private fun queryMessages(
            appContext: Context,
            minIdExclusive: Long,
            limit: Int,
        ): List<SmsProviderMessage> {
            val selection = if (minIdExclusive > 0L) "${Telephony.Sms._ID} > ?" else null
            val selectionArgs = if (minIdExclusive > 0L) arrayOf(minIdExclusive.toString()) else null
            return try {
                val cursor = try {
                    appContext.contentResolver.query(
                        Telephony.Sms.Inbox.CONTENT_URI,
                        SMS_PROJECTION_WITH_SUB,
                        selection,
                        selectionArgs,
                        "${Telephony.Sms._ID} DESC",
                    )
                } catch (_: IllegalArgumentException) {
                    appContext.contentResolver.query(
                        Telephony.Sms.Inbox.CONTENT_URI,
                        BASE_PROJECTION,
                        selection,
                        selectionArgs,
                        "${Telephony.Sms._ID} DESC",
                    )
                }
                cursor?.use { c ->
                    val idIndex = c.getColumnIndexOrThrow(Telephony.Sms._ID)
                    val addressIndex = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                    val bodyIndex = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
                    val dateIndex = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
                    val subIndex = c.getColumnIndex(Telephony.Sms.SUBSCRIPTION_ID)
                    val result = mutableListOf<SmsProviderMessage>()

                    while (c.moveToNext() && result.size < limit) {
                        val subId = if (subIndex >= 0 && !c.isNull(subIndex)) c.getInt(subIndex) else -1
                        result += SmsProviderMessage(
                            id = c.getLong(idIndex),
                            sender = c.getString(addressIndex),
                            body = c.getString(bodyIndex),
                            dateMillis = c.getLong(dateIndex),
                            simSlot = SimSlotHelper.extractSimSlotFromSubId(subId),
                        )
                    }

                    result
                }.orEmpty()
            } catch (throwable: Throwable) {
                Log.e(TAG, "Query inbox sms failed", throwable)
                EventLogStore.append(
                    appContext,
                    "失败",
                    LogCodes.ERR_INBOX_QUERY,
                    "读取系统收件箱失败，请确认短信读取权限已开启",
                )
                emptyList()
            }
        }

        fun register(context: Context): SmsObserver? {
            val appContext = context.applicationContext
            if (!hasReadSmsPermission(appContext)) {
                EventLogStore.append(
                    appContext,
                    "权限",
                    LogCodes.ERR_NO_READ_SMS_PERM,
                    "未开启收件箱监控：缺少读取短信权限",
                )
                return null
            }

            val handlerThread = HandlerThread("sms-content-observer").apply { start() }
            val observer = SmsObserver(
                appContext = appContext,
                handler = Handler(handlerThread.looper),
                handlerThread = handlerThread,
            )
            observer.seedLatestMessageId()
            appContext.contentResolver.registerContentObserver(
                Uri.parse("content://sms"),
                true,
                observer,
            )
            EventLogStore.append(
                appContext,
                "监听",
                LogCodes.SVC_OBSERVER_READY,
                "已开启收件箱实时监控，防止系统漏发短信广播",
            )
            return observer
        }

        private fun hasReadSmsPermission(context: Context): Boolean {
            return context.checkSelfPermission(Manifest.permission.READ_SMS) ==
                PackageManager.PERMISSION_GRANTED
        }
    }
}
