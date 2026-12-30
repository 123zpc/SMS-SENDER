package com.smsagent.dispatcher

import com.smsagent.data.SmsForwardStatus
import com.smsagent.data.SmsMessageEntity
import com.smsagent.sms.IncomingSms
import com.smsagent.state.LogCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsDispatcherLogicTest {

    @Test
    fun distinguishesRetryableAndNonRetryableLogCodes() {
        assertFalse(SmsDispatcher.isRetryableLogCode(LogCodes.ERR_HTTP_AUTH))
        assertFalse(SmsDispatcher.isRetryableLogCode(LogCodes.ERR_HTTP_NOT_FOUND))
        assertFalse(SmsDispatcher.isRetryableLogCode(LogCodes.ERR_HTTP_CLIENT))
        assertFalse(SmsDispatcher.isRetryableLogCode(LogCodes.ERR_INVALID_URL))
        assertFalse(SmsDispatcher.isRetryableLogCode(LogCodes.ERR_API_UNCONFIGURED))
        assertFalse(SmsDispatcher.isRetryableLogCode(LogCodes.ERR_SCRIPT_EMPTY))
        assertFalse(SmsDispatcher.isRetryableLogCode(LogCodes.ERR_SCRIPT_RUNTIME))
        assertFalse(SmsDispatcher.isRetryableLogCode(LogCodes.ERR_SCRIPT_TIMEOUT))

        assertTrue(SmsDispatcher.isRetryableLogCode(LogCodes.ERR_HTTP_SERVER))
        assertTrue(SmsDispatcher.isRetryableLogCode(LogCodes.ERR_HTTP_RATE_LIMIT))
        assertTrue(SmsDispatcher.isRetryableLogCode(LogCodes.ERR_NET_TIMEOUT))
        assertTrue(SmsDispatcher.isRetryableLogCode(LogCodes.ERR_NET_DNS))
        assertTrue(SmsDispatcher.isRetryableLogCode(LogCodes.ERR_NET_CONNECT))
        assertTrue(SmsDispatcher.isRetryableLogCode(LogCodes.ERR_NET_IO))
    }

    @Test
    fun parsesStoredErrorTagForRetryability() {
        assertFalse(SmsDispatcher.isRetryableStoredError("[E210] 鉴权失败"))
        assertFalse(SmsDispatcher.isRetryableStoredError("[E301] 脚本语法错误"))
        assertTrue(SmsDispatcher.isRetryableStoredError("[E214] 目标服务器内部异常"))
        assertTrue(SmsDispatcher.isRetryableStoredError("[E202] 请求超时"))
        assertTrue(SmsDispatcher.isRetryableStoredError(null))
        assertTrue(SmsDispatcher.isRetryableStoredError("未带错误码的历史异常"))
    }

    @Test
    fun normalizesSendersWithCountryCodeAndFormatting() {
        assertTrue(SmsDispatcher.isSameSender("+8613800138000", "13800138000"))
        assertTrue(SmsDispatcher.isSameSender("138-0013-8000", "138 0013 8000"))
        assertFalse(SmsDispatcher.isSameSender("10086", "10010"))
    }

    @Test
    fun matchesDuplicateSmsWhileGuardingShortBodies() {
        val now = 1_700_000_000_000L
        val existingExact = entity(sender = "10086", body = "您的验证码是 123456，5分钟内有效。", now = now)
        val exactIncoming = IncomingSms.fromRaw("+8610086", "您的验证码是123456，5分钟内有效。", now)
        assertNotNull(SmsDispatcher.findMatchedMessage(exactIncoming, listOf(existingExact)))

        val shortExisting = entity(sender = "10086", body = "回复1退订", now = now)
        val shortDifferent = IncomingSms.fromRaw("10086", "回复1退订或回复2查询余额", now)
        assertNull(SmsDispatcher.findMatchedMessage(shortDifferent, listOf(shortExisting)))

        val longExisting = entity(
            sender = "95555",
            body = "您尾号8888的储蓄卡于12月30日收入人民币100.00元，当前余额500.00元。",
            now = now,
        )
        val prefixIncoming = IncomingSms.fromRaw(
            sender = "95555",
            body = "您尾号8888的储蓄卡于12月30日收入人民币100.00元，当前余额500.00元",
            receivedAtMillis = now,
        )
        assertEquals(longExisting.id, SmsDispatcher.findMatchedMessage(prefixIncoming, listOf(longExisting))?.id)

        val distinctIncoming = IncomingSms.fromRaw("95555", "您的信用卡账单已出，本期应还 320.00 元，还款日 1 月 15 日。", now)
        assertNull(SmsDispatcher.findMatchedMessage(distinctIncoming, listOf(longExisting)))
    }

    private fun entity(sender: String, body: String, now: Long): SmsMessageEntity {
        return SmsMessageEntity(
            id = 42L,
            sender = sender,
            body = body,
            receivedAtMillis = now,
            messageHash = (sender + body).hashCode(),
            source = SmsSource.BROADCAST,
            status = SmsForwardStatus.SENT,
            createdAtMillis = now,
            updatedAtMillis = now,
        )
    }
}
