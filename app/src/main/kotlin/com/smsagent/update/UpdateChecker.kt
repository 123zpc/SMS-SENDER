package com.smsagent.update

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.smsagent.R
import com.smsagent.network.HttpClientProvider
import com.smsagent.util.TimeFormatter
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

object UpdateChecker {

    const val REPO_URL = "https://github.com/123zpc/SMS-SENDER"
    const val RELEASES_PAGE_URL = "https://github.com/123zpc/SMS-SENDER/releases"
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/123zpc/SMS-SENDER/releases/latest"
    private const val LATEST_RELEASE_PAGE =
        "https://github.com/123zpc/SMS-SENDER/releases/latest"
    private const val MAX_DIRECT_TEXT_BYTES = 16 * 1024

    private val client: OkHttpClient = HttpClientProvider.create(
        connectTimeoutSec = 5,
        readTimeoutSec = 8,
        writeTimeoutSec = 8,
        callTimeoutSec = 12,
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    fun getCurrentVersionName(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
                ?.takeIf { it.isNotBlank() }
                ?: "dev"
        } catch (_: Exception) {
            "dev"
        }
    }

    fun checkAsync(
        context: Context,
        currentVersion: String,
        onResult: (UpdateCheckResult) -> Unit,
    ) {
        thread(name = "sms-sender-update-check") {
            val result = checkSync(context, currentVersion)
            mainHandler.post { onResult(result) }
        }
    }

    fun checkSync(context: Context, currentVersion: String): UpdateCheckResult {
        val cachedBody = UpdatePreferences.getCachedBody(context)

        // 首选跳转检查：不走 API，没有次数限制，手动点也不用等——每次点都真去问一次最新版。
        checkViaRedirect(context, currentVersion)?.let { return it }

        // 跳转检查拿不到结果时：30 分钟内已经成功查过一次，直接用缓存，不再发请求。
        if (UpdatePreferences.isManualCheckTooSoon(context) && !cachedBody.isNullOrBlank()) {
            return parseReleaseBody(cachedBody, currentVersion)
        }

        // 回落到 API 检查（带 ETag 缓存）。
        return checkViaApi(context, currentVersion, cachedBody)
    }

    /**
     * 用 HEAD 请求访问 releases/latest，跟随跳转到最新 Release 页，从最终 URL
     * 取 tag；不调 API，不消耗限流次数。拿不到 tag 时返回 null，让调用方回落到 API。
     */
    private fun checkViaRedirect(context: Context, currentVersion: String): UpdateCheckResult? {
        val request = Request.Builder()
            .url(LATEST_RELEASE_PAGE)
            .header("User-Agent", "SMS-SENDER/$currentVersion")
            .head()
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                val finalUrl = response.request.url.toString()
                val tagName = finalUrl.substringAfter("/releases/tag/", "")
                    .substringBefore("?").trim()
                if (tagName.isBlank()) return null
                if (!VersionComparator.isNewer(currentVersion, tagName)) {
                    return UpdateCheckResult.UpToDate(
                        currentVersion = VersionComparator.normalize(currentVersion),
                        latestTag = tagName,
                    )
                }
                // 有新版：先尝试 API 获取完整信息，缺失字段或限流时再从 Release 直链附件兜底。
                val apiResult = fetchReleaseInfo(context, currentVersion, expectedTag = tagName)
                if (apiResult is UpdateCheckResult.UpdateAvailable) {
                    val backfilledNotes = if (apiResult.info.changelog == ReleaseNotesParser.EMPTY_PLACEHOLDER) {
                        fetchDirectReleaseNotes(tagName, currentVersion)
                    } else {
                        null
                    }
                    val backfilledSha = if (apiResult.info.apkSha256 == null) {
                        fetchDirectApkSha256(tagName, currentVersion)
                    } else {
                        null
                    }
                    return UpdateCheckResult.UpdateAvailable(
                        apiResult.info.copy(
                            changelog = backfilledNotes ?: apiResult.info.changelog,
                            apkSha256 = backfilledSha ?: apiResult.info.apkSha256,
                        ),
                    )
                }

                val apkUrl = downloadUrlForTag(tagName)
                val directNotes = fetchDirectReleaseNotes(tagName, currentVersion)
                val directSha256 = fetchDirectApkSha256(tagName, currentVersion)
                val directSize = fetchDirectApkSize(apkUrl, currentVersion)
                UpdateCheckResult.UpdateAvailable(
                    UpdateInfo(
                        tagName = tagName,
                        versionName = VersionComparator.normalize(tagName),
                        releaseName = tagName,
                        changelog = ReleaseNotesParser.normalizeReleaseNotes(directNotes),
                        htmlUrl = finalUrl,
                        apkDownloadUrl = apkUrl,
                        apkSizeBytes = directSize,
                        publishedAt = "",
                        apkSha256 = directSha256,
                    ),
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    /** 发布 APK 的地址是按版本命名的固定格式，可直接拼出来，不用等 API 返回。 */
    private fun downloadUrlForTag(tagName: String): String {
        return "https://github.com/123zpc/SMS-SENDER/releases/download/" +
            "$tagName/SMS-SENDER-$tagName.apk"
    }

    private fun notesUrlForTag(tagName: String): String {
        return "https://github.com/123zpc/SMS-SENDER/releases/download/" +
            "$tagName/SMS-SENDER-$tagName.notes.txt"
    }

    private fun sha256UrlForTag(tagName: String): String {
        return "https://github.com/123zpc/SMS-SENDER/releases/download/" +
            "$tagName/SMS-SENDER-$tagName.apk.sha256"
    }

    private fun fetchDirectText(
        url: String,
        currentVersion: String,
        maxBytes: Int = MAX_DIRECT_TEXT_BYTES,
    ): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "SMS-SENDER/$currentVersion")
            .get()
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(2048)
                var total = 0
                response.body.byteStream().use { input ->
                    while (total < maxBytes) {
                        val remaining = maxBytes - total
                        val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        total += read
                    }
                }
                val text = out.toString(StandardCharsets.UTF_8.name())
                text.takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchDirectReleaseNotes(tagName: String, currentVersion: String): String? {
        val raw = fetchDirectText(notesUrlForTag(tagName), currentVersion) ?: return null
        val normalized = ReleaseNotesParser.normalizeReleaseNotes(raw)
        return normalized.takeUnless { it == ReleaseNotesParser.EMPTY_PLACEHOLDER }
    }

    private fun fetchDirectApkSha256(tagName: String, currentVersion: String): String? {
        val raw = fetchDirectText(sha256UrlForTag(tagName), currentVersion, maxBytes = 1024)
            ?: return null
        return ReleaseNotesParser.parseSha256File(raw)
    }

    private fun fetchDirectApkSize(apkUrl: String, currentVersion: String): Long {
        val request = Request.Builder()
            .url(apkUrl)
            .header("User-Agent", "SMS-SENDER/$currentVersion")
            .head()
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return 0L
                val length = response.header("Content-Length")?.trim()?.toLongOrNull() ?: 0L
                if (length > 0L) length else 0L
            }
        } catch (_: Exception) {
            0L
        }
    }

    /** 调 API 拿最新 Release 的完整信息；仅在缓存 tag 匹配 expectedTag 时携带旧 ETag，避免 304 误用旧版缓存。 */
    private fun fetchReleaseInfo(
        context: Context,
        currentVersion: String,
        expectedTag: String,
    ): UpdateCheckResult? {
        val cachedBody = UpdatePreferences.getCachedBody(context)
        val cachedTag = cachedBody?.let {
            runCatching { JSONObject(it).optString("tag_name", "").trim() }.getOrNull()
        }
        val expectedNormalized = VersionComparator.normalize(expectedTag)
        val cacheMatchesExpected = !cachedTag.isNullOrBlank() &&
            VersionComparator.normalize(cachedTag) == expectedNormalized

        val requestBuilder = Request.Builder()
            .url(LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SMS-SENDER/$currentVersion")
        val etag = UpdatePreferences.getCachedEtag(context)
        if (!etag.isNullOrBlank() && cacheMatchesExpected) {
            requestBuilder.header("If-None-Match", etag)
        }
        return try {
            client.newCall(requestBuilder.get().build()).execute().use { response ->
                when (response.code) {
                    304 -> {
                        if (!cacheMatchesExpected || cachedBody.isNullOrBlank()) return null
                        val cached = parseReleaseBody(cachedBody, currentVersion)
                        if (cached is UpdateCheckResult.UpdateAvailable &&
                            VersionComparator.normalize(cached.info.tagName) == expectedNormalized
                        ) {
                            UpdatePreferences.markCheckedNow(context)
                            return cached
                        }
                        return null
                    }
                    403, 404 -> return null
                }
                if (!response.isSuccessful) return null
                val body = response.body.string()
                if (body.isBlank()) return null
                UpdatePreferences.saveCachedRelease(context, response.header("ETag"), body)
                UpdatePreferences.markCheckedNow(context)
                val parsed = parseReleaseBody(body, currentVersion)
                if (parsed is UpdateCheckResult.UpdateAvailable &&
                    VersionComparator.normalize(parsed.info.tagName) == expectedNormalized
                ) {
                    parsed
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun checkViaApi(
        context: Context,
        currentVersion: String,
        cachedBody: String?,
    ): UpdateCheckResult {
        val requestBuilder = Request.Builder()
            .url(LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SMS-SENDER/$currentVersion")
        val etag = UpdatePreferences.getCachedEtag(context)
        if (!etag.isNullOrBlank()) {
            // 条件请求：服务端无变化时返回 304，该次请求不计入限流次数。
            requestBuilder.header("If-None-Match", etag)
        }
        val request = requestBuilder.get().build()

        return try {
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    304 -> {
                        if (!cachedBody.isNullOrBlank()) {
                            UpdatePreferences.markCheckedNow(context)
                            return parseReleaseBody(cachedBody, currentVersion)
                        }
                        return UpdateCheckResult.Error("服务端返回空内容")
                    }
                    403 -> {
                        val resetAtMillis = parseRateLimitReset(
                            response.header("X-RateLimit-Reset"),
                        )
                        if (resetAtMillis > 0L) {
                            UpdatePreferences.saveRateLimitResetAt(context, resetAtMillis)
                        }
                        if (!cachedBody.isNullOrBlank()) {
                            return parseReleaseBody(cachedBody, currentVersion)
                        }
                        return UpdateCheckResult.Error(rateLimitMessage(context, resetAtMillis))
                    }
                    404 -> return UpdateCheckResult.Error("未找到已发布的 Release 版本")
                }
                if (!response.isSuccessful) {
                    if (!cachedBody.isNullOrBlank()) {
                        return parseReleaseBody(cachedBody, currentVersion)
                    }
                    return UpdateCheckResult.Error("检查更新失败 (HTTP ${response.code})")
                }

                val body = response.body.string()
                if (body.isBlank()) {
                    if (!cachedBody.isNullOrBlank()) {
                        return parseReleaseBody(cachedBody, currentVersion)
                    }
                    return UpdateCheckResult.Error("服务端返回空内容")
                }

                UpdatePreferences.saveCachedRelease(context, response.header("ETag"), body)
                UpdatePreferences.markCheckedNow(context)
                parseReleaseBody(body, currentVersion)
            }
        } catch (_: IOException) {
            if (!cachedBody.isNullOrBlank()) {
                return parseReleaseBody(cachedBody, currentVersion)
            }
            UpdateCheckResult.Error("网络连接失败，请检查网络后重试")
        } catch (_: Exception) {
            UpdateCheckResult.Error("检查更新时发生异常，请稍后重试")
        }
    }

    private fun parseReleaseBody(body: String, currentVersion: String): UpdateCheckResult {
        val json = try {
            JSONObject(body)
        } catch (_: Exception) {
            return UpdateCheckResult.Error("版本信息格式异常")
        }
        val tagName = json.optString("tag_name", "").trim()
        if (tagName.isBlank()) {
            return UpdateCheckResult.Error("版本信息格式异常")
        }

        val normalizedRemote = VersionComparator.normalize(tagName)
        if (!VersionComparator.isNewer(currentVersion, tagName)) {
            return UpdateCheckResult.UpToDate(
                currentVersion = VersionComparator.normalize(currentVersion),
                latestTag = tagName,
            )
        }

        val releaseName = json.optString("name", "").trim().ifBlank { tagName }
        val rawNotes = if (json.isNull("body")) "" else json.optString("body", "")
        val changelog = ReleaseNotesParser.normalizeReleaseNotes(rawNotes)
        val htmlUrl = json.optString("html_url", "").trim().ifBlank { RELEASES_PAGE_URL }
        val publishedAt = json.optString("published_at", "").trim()

        var apkUrl: String? = null
        var apkSize = 0L
        var apkSha256: String? = null
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                val downloadUrl = asset.optString("browser_download_url", "")
                if (name.endsWith(".apk", ignoreCase = true) && downloadUrl.isNotBlank()) {
                    apkUrl = downloadUrl
                    apkSize = asset.optLong("size", 0L)
                    val digest = asset.optString("digest", "").trim()
                    if (digest.startsWith("sha256:", ignoreCase = true)) {
                        val hex = digest.substringAfter(":").trim().lowercase()
                        if (hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' }) {
                            apkSha256 = hex
                        }
                    }
                    break
                }
            }
        }
        if (apkUrl.isNullOrBlank()) {
            apkUrl = downloadUrlForTag(tagName)
        }

        return UpdateCheckResult.UpdateAvailable(
            UpdateInfo(
                tagName = tagName,
                versionName = normalizedRemote,
                releaseName = releaseName,
                changelog = changelog,
                htmlUrl = htmlUrl,
                apkDownloadUrl = apkUrl,
                apkSizeBytes = apkSize,
                publishedAt = publishedAt,
                apkSha256 = apkSha256,
            ),
        )
    }

    /** X-RateLimit-Reset 是 UTC 秒级时间戳，转成毫秒；解析失败返回 0。 */
    private fun parseRateLimitReset(headerValue: String?): Long {
        val seconds = headerValue?.trim()?.toLongOrNull() ?: return 0L
        if (seconds <= 0L) return 0L
        return seconds * 1000L
    }

    private fun rateLimitMessage(context: Context, resetAtMillis: Long): String {
        if (resetAtMillis > System.currentTimeMillis()) {
            val time = TimeFormatter.formatHourMinute(resetAtMillis)
            return context.getString(R.string.update_rate_limited_timed, time)
        }
        return context.getString(R.string.update_rate_limited)
    }
}
