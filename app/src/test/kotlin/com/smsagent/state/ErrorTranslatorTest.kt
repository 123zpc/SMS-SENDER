package com.smsagent.state

import com.smsagent.data.SmsForwardStatus
import com.smsagent.dispatcher.SmsSource
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorTranslatorTest {

    @Test
    fun classifiesHttpStatusCodes() {
        assertEquals(LogCodes.ERR_HTTP_AUTH, ErrorTranslator.classifyHttpStatus(401).code)
        assertEquals(LogCodes.ERR_HTTP_AUTH, ErrorTranslator.classifyHttpStatus(403).code)
        assertEquals(LogCodes.ERR_HTTP_NOT_FOUND, ErrorTranslator.classifyHttpStatus(404).code)
        assertEquals(LogCodes.ERR_HTTP_RATE_LIMIT, ErrorTranslator.classifyHttpStatus(429).code)
        assertEquals(LogCodes.ERR_HTTP_CLIENT, ErrorTranslator.classifyHttpStatus(400).code)
        assertEquals(LogCodes.ERR_HTTP_CLIENT, ErrorTranslator.classifyHttpStatus(422).code)
        assertEquals(LogCodes.ERR_HTTP_SERVER, ErrorTranslator.classifyHttpStatus(500).code)
        assertEquals(LogCodes.ERR_HTTP_SERVER, ErrorTranslator.classifyHttpStatus(502).code)
    }

    @Test
    fun classifiesNetworkErrorsAndNestedCauses() {
        assertEquals(
            LogCodes.ERR_NET_DNS,
            ErrorTranslator.classifyNetworkError(UnknownHostException("bad.host")).code,
        )
        assertEquals(
            LogCodes.ERR_NET_TIMEOUT,
            ErrorTranslator.classifyNetworkError(SocketTimeoutException("timeout")).code,
        )
        assertEquals(
            LogCodes.ERR_NET_CONNECT,
            ErrorTranslator.classifyNetworkError(ConnectException("refused")).code,
        )
        assertEquals(
            LogCodes.ERR_NET_SSL,
            ErrorTranslator.classifyNetworkError(SSLException("handshake")).code,
        )
        assertEquals(
            LogCodes.ERR_NET_IO,
            ErrorTranslator.classifyNetworkError(IOException("reset")).code,
        )

        val wrapped = RuntimeException("wrapper", SocketTimeoutException("nested"))
        assertEquals(LogCodes.ERR_NET_TIMEOUT, ErrorTranslator.classifyNetworkError(wrapped).code)
    }

    @Test
    fun mapsSourceStatusAndBootLabels() {
        assertEquals("通知监听", ErrorTranslator.sourceLabel(SmsSource.NOTIFICATION))
        assertEquals("短信到达", ErrorTranslator.sourceLabel(SmsSource.BROADCAST))
        assertEquals("收件箱监控", ErrorTranslator.sourceLabel(SmsSource.CONTENT_OBSERVER))
        assertEquals("网络恢复补发", ErrorTranslator.sourceLabel(SmsSource.RETRY_WORKER))
        assertEquals("手动转发", ErrorTranslator.sourceLabel(SmsSource.MANUAL))

        assertEquals("已发送", ErrorTranslator.statusLabel(SmsForwardStatus.SENT))
        assertEquals("已忽略", ErrorTranslator.statusLabel(SmsForwardStatus.SKIPPED))
        assertEquals("发送失败", ErrorTranslator.statusLabel(SmsForwardStatus.FAILED))
        assertEquals("待发送", ErrorTranslator.statusLabel(SmsForwardStatus.PENDING))

        assertEquals("应用版本已更新", ErrorTranslator.bootActionLabel("android.intent.action.MY_PACKAGE_REPLACED"))
        assertTrue(ErrorTranslator.bootActionLabel("android.intent.action.BOOT_COMPLETED").contains("开机"))
    }
}
