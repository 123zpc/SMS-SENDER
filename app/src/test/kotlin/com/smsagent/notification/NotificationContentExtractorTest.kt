package com.smsagent.notification

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationContentExtractorTest {

    @Test
    fun composesStandardTitleAndTextAndDropsRedundantAppName() {
        val body = NotificationContentExtractor.composeBody(
            NotificationContentExtractor.RawFields(
                appName = "QQ邮箱",
                title = "QQ邮箱",
                text = "您有 1 封新邮件",
            ),
        )
        assertEquals("您有 1 封新邮件", body)
    }

    @Test
    fun preservesDistinctSubjectWithBigTextAndSkipsOverlap() {
        val distinct = NotificationContentExtractor.composeBody(
            NotificationContentExtractor.RawFields(
                appName = "QQ邮箱",
                title = "张三",
                text = "项目进度确认",
                bigText = "请确认本周五前能否完成联调。",
            ),
        )
        assertEquals("张三\n项目进度确认\n请确认本周五前能否完成联调。", distinct)

        val overlapping = NotificationContentExtractor.composeBody(
            NotificationContentExtractor.RawFields(
                appName = "QQ邮箱",
                title = "张三",
                text = "项目进度确认",
                bigText = "项目进度确认：请确认本周五前能否完成联调。",
            ),
        )
        assertEquals("张三\n项目进度确认：请确认本周五前能否完成联调。", overlapping)
    }

    @Test
    fun composesInboxStyleLinesWithBigTitleAndSubText() {
        val body = NotificationContentExtractor.composeBody(
            NotificationContentExtractor.RawFields(
                appName = "QQ邮箱",
                title = "2封新邮件",
                bigTitle = "收件箱 · 2封新邮件",
                subText = "me@qq.com",
                textLines = listOf(
                    "GitHub: Release v1.3.22 published",
                    "银行账单: 本期账单已生成",
                    "   ",
                ),
            ),
        )
        assertEquals(
            "收件箱 · 2封新邮件 · me@qq.com\nGitHub: Release v1.3.22 published\n银行账单: 本期账单已生成",
            body,
        )
    }

    @Test
    fun prefersMessagingStyleAndCapsToLastFive() {
        val body = NotificationContentExtractor.composeBody(
            NotificationContentExtractor.RawFields(
                appName = "微信",
                title = "工作群",
                messages = listOf("a", "b", "c", "d", "e", "f"),
                text = "f",
            ),
        )
        assertEquals("工作群\nb\nc\nd\ne\nf", body)
    }

    @Test
    fun fallsBackToSummaryAndTickerAndReturnsBlankWhenEmpty() {
        assertEquals(
            "1 封未读邮件",
            NotificationContentExtractor.composeBody(
                NotificationContentExtractor.RawFields(appName = "QQ邮箱", summaryText = "1 封未读邮件"),
            ),
        )
        assertEquals(
            "新邮件到达",
            NotificationContentExtractor.composeBody(
                NotificationContentExtractor.RawFields(appName = "QQ邮箱", tickerText = "新邮件到达"),
            ),
        )
        assertEquals(
            "",
            NotificationContentExtractor.composeBody(
                NotificationContentExtractor.RawFields(appName = "QQ邮箱", title = "   ", text = "  "),
            ),
        )
    }
}
