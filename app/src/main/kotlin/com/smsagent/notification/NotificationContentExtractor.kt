package com.smsagent.notification

/**
 * Pure-JVM composer that merges standard and expanded Android notification fields
 * (BigText, InboxStyle text lines, MessagingStyle messages, sub-text, summary, ticker)
 * into a concise, non-duplicated body string.
 */
object NotificationContentExtractor {

    private const val MAX_TEXT_LINES = 8
    private const val MAX_MESSAGES = 5

    data class RawFields(
        val appName: String,
        val title: String = "",
        val bigTitle: String = "",
        val subText: String = "",
        val text: String = "",
        val bigText: String = "",
        val textLines: List<String> = emptyList(),
        val messages: List<String> = emptyList(),
        val summaryText: String = "",
        val tickerText: String = "",
    )

    fun composeBody(fields: RawFields): String {
        val appName = fields.appName.trim()
        val title = fields.title.trim()
        val bigTitle = fields.bigTitle.trim()
        val subText = fields.subText.trim()
        val text = fields.text.trim()
        val bigText = fields.bigText.trim()
        val summaryText = fields.summaryText.trim()
        val tickerText = fields.tickerText.trim()

        val cleanedMessages = fields.messages
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .takeLast(MAX_MESSAGES)
        val cleanedLines = fields.textLines
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_TEXT_LINES)

        val effectiveTitle = bigTitle.ifBlank { title }

        val detail = when {
            cleanedMessages.isNotEmpty() -> cleanedMessages.joinToString("\n")
            cleanedLines.isNotEmpty() -> cleanedLines.joinToString("\n")
            bigText.isNotBlank() -> {
                if (
                    text.isNotBlank() &&
                    text != effectiveTitle &&
                    !bigText.contains(text) &&
                    !text.contains(bigText)
                ) {
                    "$text\n$bigText"
                } else {
                    bigText
                }
            }
            text.isNotBlank() -> text
            summaryText.isNotBlank() -> summaryText
            tickerText.isNotBlank() -> tickerText
            else -> ""
        }

        val baseTitle = effectiveTitle.takeUnless { it.isBlank() || it == appName }.orEmpty()
        val includeSubText = subText.isNotBlank() &&
            subText != appName &&
            !baseTitle.contains(subText) &&
            !detail.contains(subText)
        val header = when {
            baseTitle.isNotBlank() && includeSubText -> "$baseTitle · $subText"
            baseTitle.isNotBlank() -> baseTitle
            includeSubText -> subText
            else -> ""
        }

        return when {
            header.isBlank() -> detail
            detail.isBlank() -> header
            detail.startsWith(header) -> detail
            else -> "$header\n$detail"
        }
    }
}
