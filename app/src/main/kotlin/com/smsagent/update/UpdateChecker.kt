package com.smsagent.update

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

object UpdateChecker {

    const val REPO_URL = "https://github.com/123zpc/SMS-SENDER"
    const val RELEASES_PAGE_URL = "https://github.com/123zpc/SMS-SENDER/releases"
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/123zpc/SMS-SENDER/releases/latest"

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    private val mainHandler = Handler(Looper.getMainLooper())

    fun getCurrentVersionName(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
                ?.takeIf { it.isNotBlank() }
                ?: "1.2.4"
        } catch (_: Exception) {
            "1.2.4"
        }
    }

    fun checkAsync(
        currentVersion: String,
        onResult: (UpdateCheckResult) -> Unit,
    ) {
        thread(name = "sms-sender-update-check") {
            val result = checkSync(currentVersion)
            mainHandler.post { onResult(result) }
        }
    }

    fun checkSync(currentVersion: String): UpdateCheckResult {
        val request = Request.Builder()
            .url(LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SMS-SENDER/$currentVersion")
            .get()
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    403 -> return UpdateCheckResult.Error("GitHub API 请求频率受限，请稍后再试")
                    404 -> return UpdateCheckResult.Error("未找到已发布的 Release 版本")
                }
                if (!response.isSuccessful) {
                    return UpdateCheckResult.Error("检查更新失败 (HTTP ${response.code})")
                }

                val body = response.body.string()
                if (body.isBlank()) {
                    return UpdateCheckResult.Error("服务端返回空内容")
                }

                val json = JSONObject(body)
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
                val changelog = rawNotes.trim().ifBlank { "此版本未附带更新说明" }
                val htmlUrl = json.optString("html_url", "").trim().ifBlank { RELEASES_PAGE_URL }
                val publishedAt = json.optString("published_at", "").trim()

                var apkUrl: String? = null
                var apkSize = 0L
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name", "")
                        val downloadUrl = asset.optString("browser_download_url", "")
                        if (name.endsWith(".apk", ignoreCase = true) && downloadUrl.isNotBlank()) {
                            apkUrl = downloadUrl
                            apkSize = asset.optLong("size", 0L)
                            break
                        }
                    }
                }

                UpdateCheckResult.UpdateAvailable(
                    UpdateInfo(
                        tagName = tagName,
                        versionName = normalizedRemote,
                        releaseName = releaseName,
                        changelog = changelog,
                        htmlUrl = htmlUrl,
                        apkDownloadUrl = apkUrl,
                        apkSizeBytes = apkSize,
                        publishedAt = publishedAt,
                    ),
                )
            }
        } catch (_: IOException) {
            UpdateCheckResult.Error("网络连接失败，请检查网络后重试")
        } catch (e: Exception) {
            UpdateCheckResult.Error("检查更新异常：${e.message ?: e.javaClass.simpleName}")
        }
    }
}
