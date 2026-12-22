package com.smsagent.update

object VersionComparator {

    /**
     * Returns true if [remoteVersion] is strictly newer than [localVersion].
     * Supports prefixes like "v1.2.4", multi-segment versions like "1.10.0",
     * and strips pre-release/build suffixes for numeric comparison.
     */
    fun isNewer(localVersion: String, remoteVersion: String): Boolean {
        val localParts = parseNumericParts(localVersion)
        val remoteParts = parseNumericParts(remoteVersion)
        if (localParts.isEmpty() || remoteParts.isEmpty()) {
            return normalize(localVersion) != normalize(remoteVersion) && remoteVersion.isNotBlank()
        }

        val maxLen = maxOf(localParts.size, remoteParts.size)
        for (i in 0 until maxLen) {
            val l = localParts.getOrElse(i) { 0 }
            val r = remoteParts.getOrElse(i) { 0 }
            if (r != l) {
                return r > l
            }
        }
        return false
    }

    fun normalize(version: String): String {
        return version.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
            .trim()
    }

    private fun parseNumericParts(version: String): List<Int> {
        val cleaned = normalize(version)
        if (cleaned.isBlank()) return emptyList()
        return cleaned.split('.').map { segment ->
            segment.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
    }
}
