package com.smsagent.sms

object VerificationCodeExtractor {

    private val noisePatterns = listOf(
        Regex("""https?://\S+""", RegexOption.IGNORE_CASE),
        Regex("""\b\d{4}[-/.年]\d{1,2}[-/.月]\d{1,2}日?"""),
        Regex("""\d{1,2}月\d{1,2}日"""),
        // 裸日期 20261228（8 位）常被误认成验证码，先屏蔽。
        Regex("""(?<!\d)(?:19|20)\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])(?!\d)"""),
        // 只有年份，如“2026年”，也不是验证码。
        Regex("""(?<!\d)(?:19|20)\d{2}年"""),
        Regex("""(?<!\d)\d{1,2}:\d{2}(?::\d{2})?(?!\d)"""),
        Regex("""[¥￥$€£]\s*\d+(?:[.,]\d+)?"""),
        Regex("""\d+(?:\.\d+)?\s*(?:元|块|人民币|美元|USD|CNY|RMB)""", RegexOption.IGNORE_CASE),
        Regex("""(?:尾号|末四位|卡号)\s*[:：是为]?\s*\d{3,6}"""),
        Regex("""(?:订单号?|单号|流水号|运单号)\s*[:：#是为]?\s*[A-Za-z0-9-]{6,}"""),
        Regex("""(?:取件码|提货码)\s*[:：是为]?\s*[A-Za-z0-9-]{3,10}"""),
        Regex("""(?<!\d)1[3-9]\d{9}(?!\d)"""),
        Regex("""(?<!\d)\d{9,}(?!\d)"""),
    )

    private val googleCodeRegex = Regex("""\bG-(\d{4,8})\b""", RegexOption.IGNORE_CASE)

    private const val CN_KEYWORDS =
        """(?:验证码|校验码|动态码|动态口令|动态密码|安全码|登录码|确认码|授权码|随机码|激活码|一次性密码)"""
    private const val EN_KEYWORDS =
        """(?:verification\s+code|security\s+code|login\s+code|access\s+code|auth(?:entication)?\s+code|one[- ]time\s+(?:code|password)|passcode|otp|pin|code)"""

    private val cnBeforeRegex = Regex(
        """$CN_KEYWORDS[^A-Za-z0-9\n]{0,12}(\d{4,8}|(?=[A-Za-z0-9]*\d)(?=[A-Za-z0-9]*[A-Za-z])[A-Za-z0-9]{4,8})(?![A-Za-z0-9])""",
        RegexOption.IGNORE_CASE,
    )
    private val cnAfterRegex = Regex(
        """(?<![A-Za-z0-9])(\d{4,8})[^0-9A-Za-z\n]{0,12}(?:为您的|是您的|为本次|是本次|为|是)?\s*$CN_KEYWORDS""",
    )
    private val enBeforeRegex = Regex(
        """\b$EN_KEYWORDS\b[^A-Za-z0-9\n]{0,16}(?:is\s+)?(G-\d{4,8}|\d{4,8}|(?=[A-Za-z0-9]*\d)(?=[A-Za-z0-9]*[A-Za-z])[A-Za-z0-9]{4,8})(?![A-Za-z0-9])""",
        RegexOption.IGNORE_CASE,
    )
    private val enAfterRegex = Regex(
        """(?<![A-Za-z0-9])(\d{4,8})[^0-9A-Za-z\n]{0,12}(?:is\s+your\s+|as\s+your\s+)?$EN_KEYWORDS\b""",
        RegexOption.IGNORE_CASE,
    )

    private val strongNonCodeHintRegex = Regex(
        """(?:取件码|提货码|快递|驿站|丰巢|消费|支出|入账|余额|转账|还款|订单|物流|账单|充值|话费|会员|运单号|已发货)""",
    )
    private val fallbackDigitRegex = Regex("""(?<!\d)\d{4,8}(?!\d)""")

    /** "123 456"、"12 34 56"、"123-456" 这类断开写的验证码，先拼成连续数字。 */
    private val spacedDigitsRegex = Regex("""\b\d{1,3}(?:[ -]\d{1,3}){1,3}\b""")

    fun extract(messageBody: String): String {
        if (messageBody.isBlank()) {
            return ""
        }

        // 0. 归一化：全角数字/全角空格转半角，否则下面所有规则都匹配不到。
        val normalized = normalizeFullWidth(messageBody)

        // 1. 优先识别 Google G-123456 格式
        googleCodeRegex.find(normalized)?.groupValues?.getOrNull(1)?.let { return it }

        // 2. 先把断开写的数字拼起来，再屏蔽日期/时间/金额/尾号/手机号/长单号/网址/取件码干扰项
        val joined = joinSpacedDigits(normalized)
        var masked = joined
        noisePatterns.forEach { pattern ->
            masked = pattern.replace(masked, " ")
        }

        // 3. 中英文关键词前后语序匹配：先在屏蔽后的文本上找（屏蔽掉日期/订单号/
        //    手机号等干扰项，避免抓错）；没找到再在未屏蔽的文本上找一次——8 位
        //    验证码恰好长得像日期（如 20261215）时，屏蔽会把它吃掉，第二遍才能找回来。
        val keywordRegexes = listOf(cnBeforeRegex, cnAfterRegex, enBeforeRegex, enAfterRegex)
        for (text in listOf(masked, joined)) {
            for (regex in keywordRegexes) {
                val match = regex.find(text) ?: continue
                val value = match.groupValues.getOrNull(1).orEmpty()
                if (value.isNotBlank()) {
                    return if (value.startsWith("G-", ignoreCase = true)) {
                        value.substring(2)
                    } else {
                        value
                    }
                }
            }
        }

        // 4. 兜底：仅在非银行动账/快递/订单类短信中提取 4–8 位独立数字
        if (!strongNonCodeHintRegex.containsMatchIn(messageBody)) {
            return fallbackDigitRegex.find(masked)?.value.orEmpty()
        }

        return ""
    }

    private fun normalizeFullWidth(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                in '０'..'９' -> sb.append('0' + (ch - '０'))
                '　' -> sb.append(' ')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun joinSpacedDigits(text: String): String {
        return spacedDigitsRegex.replace(text) { match ->
            val joined = match.value.replace(" ", "").replace("-", "")
            // 只拼 4–8 位的；更长的多半是卡号/单号之类，留给干扰项屏蔽。
            if (joined.length in 4..8) joined else match.value
        }
    }
}
