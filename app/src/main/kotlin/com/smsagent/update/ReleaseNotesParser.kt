package com.smsagent.update

/**
 * Pure-JVM helpers for normalizing Release notes text and parsing SHA-256 asset files.
 */
object ReleaseNotesParser {

    const val EMPTY_PLACEHOLDER = "此版本未附带更新说明"

    fun normalizeReleaseNotes(rawNotes: String?): String {
        val cleaned = rawNotes.orEmpty()
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()
            .replace(Regex("\n{3,}"), "\n\n")
        return cleaned.ifBlank { EMPTY_PLACEHOLDER }
    }

    fun parseSha256File(raw: String?): String? {
        val token = raw?.trim()
            ?.split(Regex("\\s+"))
            ?.firstOrNull()
            ?.lowercase()
            ?: return null
        return token.takeIf { it.length == 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
    }
}
