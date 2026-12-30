package com.smsagent.script

import com.smsagent.dispatcher.SmsSource
import com.smsagent.sms.IncomingSms
import com.smsagent.state.LogCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomScriptEngineTest {

    private val sampleSms = IncomingSms.fromRaw(
        sender = "10086",
        body = "您尾号 8848 收入 128.50 元",
        receivedAtMillis = 1_700_000_000_000L,
        simSlot = 1,
    )

    @Test
    fun runsOnSmsWithWebhookBridgeInDryRun() {
        val script = """
            function onSms(sms, ctx) {
              log("slot=" + sms.simLabel);
              return webhook.send({ title: "SMS " + sms.sender + " " + sms.simLabel });
            }
        """.trimIndent()
        val result = CustomScriptEngine.execute(
            script = script,
            sms = sampleSms,
            source = SmsSource.BROADCAST,
            configuredApiUrl = "https://example.com/hook?title={title}&body={body}",
            dryRun = true,
        )
        assertTrue(result.successful)
        assertFalse(result.skipped)
        assertEquals(1, result.httpCalls.size)
        assertTrue(result.httpCalls[0].simulated)
        assertTrue(result.logs.any { it.contains("slot=卡1") })
    }

    @Test
    fun runsOnNotificationEntryPoint() {
        val notif = IncomingSms.fromNotification(
            appPackage = "com.tencent.mm",
            appName = "微信",
            body = "收款 66.00 元",
            receivedAtMillis = 1_700_000_000_000L,
        )
        val script = """
            function onNotification(msg, ctx) {
              log(msg.type + "|" + msg.appPackage);
              return http.post("https://example.com/notify", { app: msg.appName, text: msg.body });
            }
        """.trimIndent()
        val result = CustomScriptEngine.execute(
            script = script,
            sms = notif,
            source = SmsSource.NOTIFICATION,
            configuredApiUrl = "",
            dryRun = true,
        )
        assertTrue(result.successful)
        assertEquals(1, result.httpCalls.size)
        assertEquals("POST", result.httpCalls[0].method)
        assertTrue(result.logs.any { it == "notification|com.tencent.mm" })
    }

    @Test
    fun supportsSkipReturnObject() {
        val script = """
            function onSms(sms) {
              return { skip: true, reason: "忽略测试短信" };
            }
        """.trimIndent()
        val result = CustomScriptEngine.execute(
            script = script,
            sms = sampleSms,
            source = SmsSource.BROADCAST,
            configuredApiUrl = "",
            dryRun = true,
        )
        assertFalse(result.successful)
        assertTrue(result.skipped)
        assertEquals(LogCodes.FORWARD_SKIPPED, result.logCode)
        assertEquals("忽略测试短信", result.message)
    }

    @Test
    fun providesEncodingAndCryptoUtils() {
        val script = """
            var b64 = utils.base64Encode("hello 世界");
            var dec = utils.base64Decode(b64.slice(0, 4) + "\n" + b64.slice(4));
            var enc = utils.urlEncode("a b&c=中");
            var h64 = utils.hmacSha256Base64("secret", "msg");
            var hHex = utils.hmacSha256Hex("secret", "msg");
            var s256 = utils.sha256Hex("abc");
            var md5 = utils.md5Hex("abc");
            log("dec=" + dec);
            log("enc=" + enc);
            log("h64=" + h64.length);
            log("hHex=" + hHex.length);
            log("s256=" + s256);
            log("md5=" + md5);
            ({ skip: true, reason: "ok" });
        """.trimIndent()
        val result = CustomScriptEngine.execute(
            script = script,
            sms = sampleSms,
            source = SmsSource.BROADCAST,
            configuredApiUrl = "",
            dryRun = true,
        )
        assertTrue(result.skipped)
        assertTrue(result.logs.contains("dec=hello 世界"))
        assertTrue(result.logs.contains("enc=a%20b%26c%3D%E4%B8%AD"))
        assertTrue(result.logs.contains("h64=44"))
        assertTrue(result.logs.contains("hHex=64"))
        assertTrue(result.logs.contains("s256=ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"))
        assertTrue(result.logs.contains("md5=900150983cd24fb0d6963f7d28e17f72"))
    }

    @Test
    fun reportsErrorOnInvalidBase64Decode() {
        val result = CustomScriptEngine.execute(
            script = """utils.base64Decode("!!!not-base64!!!");""",
            sms = sampleSms,
            source = SmsSource.BROADCAST,
            configuredApiUrl = "",
            dryRun = true,
        )
        assertFalse(result.successful)
        assertEquals(LogCodes.ERR_SCRIPT_RUNTIME, result.logCode)
    }

    @Test
    fun handlesEmptyScriptRuntimeErrorTimeoutAndSandbox() {
        val emptyResult = CustomScriptEngine.execute("   ", sampleSms, SmsSource.BROADCAST, "", dryRun = true)
        assertEquals(LogCodes.ERR_SCRIPT_EMPTY, emptyResult.logCode)

        val runtimeResult = CustomScriptEngine.execute(
            script = "var x = 1;\nthrow new Error('boom');",
            sms = sampleSms,
            source = SmsSource.BROADCAST,
            configuredApiUrl = "",
            dryRun = true,
        )
        assertFalse(runtimeResult.successful)
        assertEquals(LogCodes.ERR_SCRIPT_RUNTIME, runtimeResult.logCode)
        assertTrue(runtimeResult.message.contains("2"))

        val timeoutResult = CustomScriptEngine.execute(
            script = "while (true) {}",
            sms = sampleSms,
            source = SmsSource.BROADCAST,
            configuredApiUrl = "",
            dryRun = true,
        )
        assertFalse(timeoutResult.successful)
        assertEquals(LogCodes.ERR_SCRIPT_TIMEOUT, timeoutResult.logCode)

        val sandboxResult = CustomScriptEngine.execute(
            script = "java.lang.Runtime.getRuntime();",
            sms = sampleSms,
            source = SmsSource.BROADCAST,
            configuredApiUrl = "",
            dryRun = true,
        )
        assertFalse(sandboxResult.successful)
        assertEquals(LogCodes.ERR_SCRIPT_RUNTIME, sandboxResult.logCode)
    }
}
