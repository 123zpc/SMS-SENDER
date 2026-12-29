package com.smsagent.update

data class UpdateInfo(
    val tagName: String,
    val versionName: String,
    val releaseName: String,
    val changelog: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val apkSizeBytes: Long,
    val publishedAt: String,
    val apkSha256: String? = null,
) {
    fun formattedApkSize(): String? {
        if (apkSizeBytes <= 0L) return null
        val mb = apkSizeBytes / (1024.0 * 1024.0)
        return String.format(java.util.Locale.US, "%.1f MB", mb)
    }

    fun formattedDate(): String? {
        if (publishedAt.length >= 10) {
            return publishedAt.substring(0, 10)
        }
        return publishedAt.takeIf { it.isNotBlank() }
    }
}

sealed class UpdateCheckResult {
    data class UpdateAvailable(val info: UpdateInfo) : UpdateCheckResult()
    data class UpToDate(val currentVersion: String, val latestTag: String) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}
