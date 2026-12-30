package com.smsagent.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseNotesParserTest {

    @Test
    fun normalizesLineEndingsWhitespaceAndPlaceholder() {
        assertEquals(ReleaseNotesParser.EMPTY_PLACEHOLDER, ReleaseNotesParser.normalizeReleaseNotes(null))
        assertEquals(ReleaseNotesParser.EMPTY_PLACEHOLDER, ReleaseNotesParser.normalizeReleaseNotes(""))
        assertEquals(ReleaseNotesParser.EMPTY_PLACEHOLDER, ReleaseNotesParser.normalizeReleaseNotes("   \r\n\t  "))

        val raw = "  本次更新内容：\r\n- 修复跳转抖动\r\n\r\n\r\n\r\n- 支持离线说明  \r"
        val expected = "本次更新内容：\n- 修复跳转抖动\n\n- 支持离线说明"
        assertEquals(expected, ReleaseNotesParser.normalizeReleaseNotes(raw))
    }

    @Test
    fun parsesValidSha256FileAndRejectsInvalidValues() {
        val upperHex = "A1B2C3D4".repeat(8)
        assertEquals(
            upperHex.lowercase(),
            ReleaseNotesParser.parseSha256File("  $upperHex  SMS-SENDER-v1.3.23.apk\n"),
        )
        assertNull(ReleaseNotesParser.parseSha256File(null))
        assertNull(ReleaseNotesParser.parseSha256File("   "))
        assertNull(ReleaseNotesParser.parseSha256File("abc123  SMS-SENDER.apk"))
        assertNull(ReleaseNotesParser.parseSha256File("g".repeat(64) + "  SMS-SENDER.apk"))
    }
}
