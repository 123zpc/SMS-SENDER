package com.smsagent.network

import com.smsagent.sms.IncomingSms
import com.smsagent.util.UrlEncoding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteApiTemplateRendererTest {

    @Test
    fun rendersLegacyBarkUrlWhenNoTokensPresent() {
        val url = RemoteApiTemplateRenderer.render(
            template = "https://api.day.app/mykey/",
            title = "短信来自 10086",
            sender = "10086",
            body = "验证码 123456",
            time = "2026-12-30 10:00:00",
        )
        assertNotNull(url)
        assertTrue(url!!.startsWith("https://api.day.app/mykey/"))
        assertTrue(url.contains("10086"))
        assertTrue(url.contains("123456"))
    }

    @Test
    fun rendersAllTemplatePlaceholdersWithUtf8Encoding() {
        val sms = IncomingSms.fromRaw(
            sender = "+8613800138000",
            body = "金额 12.50 元 & 备注=测试",
            receivedAtMillis = 1_700_000_000_000L,
            simSlot = 2,
        )
        val url = RemoteApiTemplateRenderer.render(
            template = "https://example.com/hook?title={title}&sender={sender}&body={body}&time={time}&sim={sim}",
            sms = sms,
        )
        assertNotNull(url)
        assertTrue(url!!.contains("sender=%2B8613800138000"))
        assertTrue(url.contains("sim=" + UrlEncoding.encode("卡2")))
        assertTrue(url.contains(UrlEncoding.encode("金额 12.50 元 & 备注=测试")))
    }

    @Test
    fun buildsNotificationTitleCorrectly() {
        val notification = IncomingSms.fromNotification(
            appPackage = "com.tencent.mm",
            appName = "微信",
            body = "收到一条新消息",
            receivedAtMillis = 1_700_000_000_000L,
        )
        assertEquals("应用通知 · 微信", notification.title)
        assertTrue(notification.isNotification)
        assertEquals("com.tencent.mm", notification.appPackage)
    }

    @Test
    fun returnsNullForBlankOrInvalidTemplate() {
        assertNull(RemoteApiTemplateRenderer.render("   ", "t", "s", "b", "time"))
        assertNull(RemoteApiTemplateRenderer.render("not-a-url/{body}", "t", "s", "b", "time"))
    }
}
