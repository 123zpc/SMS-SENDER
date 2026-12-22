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
import com.smsagent.state.AgentStateStore
import com.smsagent.state.EventLogStore

class SmsObserver private constructor(
    private val appContext: Context,
    handler: Handler,
    private val handlerThread: HandlerThread,
) : ContentObserver(handler) {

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
        runCatching { appContext.contentResolver.unregisterContentObserver(this) }
        handlerThread.quitSafely()
    }

    private fun seedLatestMessageId() {
        val latestId = queryMessages(appContext, minIdExclusive = 0L, limit = 1).firstOrNull()?.id ?: return
        if (AgentStateStore.getLastObservedSmsId(appContext) == 0L) {
            AgentStateStore.saveLastObservedSmsId(appContext, latestId)
            EventLogStore.append(appContext, "ContentObserver", "已记录短信库初始位置：id=$latestId")
        }
    }

    private fun handleChange(uri: Uri?) {
        processNewMessages(appContext, triggerUri = uri, seedIfZero = true)
    }

    private data class SmsProviderMessage(
        val id: Long,
        val sender: String?,
        val body: String?,
        val dateMillis: Long,
    )

    companion object {
        private const val TAG = "SmsObserver"
        private const val QUERY_LIMIT = 10

        private val SMS_PROJECTION = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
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
                    EventLogStore.append(appContext, "ContentObserver", "缺少 READ_SMS 权限，无法读取短信库")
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
                    "ContentObserver",
                    "短信观察指针未初始化，已自动校准：lastSeenId=$lastSeenId，latestId=$latestId",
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
            EventLogStore.append(
                appContext,
                "ContentObserver",
                "短信库变化：uri=${triggerUri ?: "SWEEP"}，new=${newMessages.size}，latestId=$nextCursor",
            )

            newMessages.forEach { providerMessage ->
                val incomingSms = IncomingSms.fromRaw(
                    sender = providerMessage.sender,
                    body = providerMessage.body,
                    receivedAtMillis = providerMessage.dateMillis,
                    systemSmsId = providerMessage.id,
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
                appContext.contentResolver.query(
                    Telephony.Sms.Inbox.CONTENT_URI,
                    SMS_PROJECTION,
                    selection,
                    selectionArgs,
                    "${Telephony.Sms._ID} DESC",
                )?.use { cursor ->
                    val idIndex = cursor.getColumnIndexOrThrow(Telephony.Sms._ID)
                    val addressIndex = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                    val bodyIndex = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
                    val dateIndex = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
                    val result = mutableListOf<SmsProviderMessage>()

                    while (cursor.moveToNext() && result.size < limit) {
                        result += SmsProviderMessage(
                            id = cursor.getLong(idIndex),
                            sender = cursor.getString(addressIndex),
                            body = cursor.getString(bodyIndex),
                            dateMillis = cursor.getLong(dateIndex),
                        )
                    }

                    result
                }.orEmpty()
            } catch (throwable: Throwable) {
                Log.e(TAG, "Query inbox sms failed", throwable)
                EventLogStore.append(
                    appContext,
                    "ContentObserver",
                    "读取短信库失败：${throwable.javaClass.name}",
                )
                emptyList()
            }
        }

        fun register(context: Context): SmsObserver? {
            val appContext = context.applicationContext
            if (!hasReadSmsPermission(appContext)) {
                EventLogStore.append(appContext, "ContentObserver", "未注册：缺少 READ_SMS 权限")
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
            EventLogStore.append(appContext, "ContentObserver", "已注册 content://sms 监听")
            return observer
        }

        private fun hasReadSmsPermission(context: Context): Boolean {
            return context.checkSelfPermission(Manifest.permission.READ_SMS) ==
                PackageManager.PERMISSION_GRANTED
        }
    }
}
