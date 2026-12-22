package com.smsagent.sms

object VerificationCodeExtractor {

    private val noisePatterns = listOf(
        Regex("""https?://\S+""", RegexOption.IGNORE_CASE),
        Regex("""\b\d{4}[-/.年]\d{1,2}[-/.月]\d{1,2}日?"""),
        Regex("""\d{1,2}月\d{1,2}日"""),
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
        """(?:验证码|校验码|动态码|动态口令|安全码|登录码|确认码|授权码|随机码|激活码|一次性密码)"""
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
        """(?:取件码|提货码|快递|驿站|丰巢|消费|支出|入账|余额|转账|还款|订单号|运单号|已发货)""",
    )
    private val fallbackDigitRegex = Regex("""(?<!\d)\d{4,8}(?!\d)""")

    fun extract(messageBody: String): String {
        if (messageBody.isBlank()) {
            return ""
        }

        // 1. 优先识别 Google G-123456 格式
        googleCodeRegex.find(messageBody)?.groupValues?.getOrNull(1)?.let { return it }

        // 2. 先屏蔽日期/时间/金额/尾号/手机号/长单号/网址/取件码干扰项
        var masked = messageBody
        noisePatterns.forEach { pattern ->
            masked = pattern.replace(masked, " ")
        }

        // 3. 中英文关键词前后语序匹配
        val keywordRegexes = listOf(cnBeforeRegex, cnAfterRegex, enBeforeRegex, enAfterRegex)
        for (regex in keywordRegexes) {
            val match = regex.find(masked) ?: continue
            val value = match.groupValues.getOrNull(1).orEmpty()
            if (value.isNotBlank()) {
                return if (value.startsWith("G-", ignoreCase = true)) {
                    value.substring(2)
                } else {
                    value
                }
            }
        }

        // 4. 兜底：仅在非银行动账/快递/订单类短信中提取 4–8 位独立数字
        if (!strongNonCodeHintRegex.containsMatchIn(messageBody)) {
            return fallbackDigitRegex.find(masked)?.value.orEmpty()
        }

        return ""
    }
}
