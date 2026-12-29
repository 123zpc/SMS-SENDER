package com.smsagent.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.smsagent.MainActivity
import com.smsagent.R
import com.smsagent.network.HttpClientProvider
import com.smsagent.state.ErrorTranslator
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.concurrent.thread
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * In-app APK updater supporting true HTTP Range resumable downloads (.part files),
 * pause/resume, background continuation, silent progress notifications,
 * SHA-256 verification, and instant install for already-downloaded packages.
 */
object UpdateInstaller {

    sealed class DownloadState {
        data object Idle : DownloadState()
        data class Downloading(
            val tagName: String,
            val downloadedBytes: Long,
            val totalBytes: Long,
            val speedBytesPerSec: Long,
        ) : DownloadState()

        data class Paused(
            val tagName: String,
            val downloadedBytes: Long,
            val totalBytes: Long,
        ) : DownloadState()

        data class Verifying(val tagName: String) : DownloadState()
        data class Completed(val tagName: String, val apkFile: File) : DownloadState()
        data class Failed(
            val tagName: String,
            val message: String,
            val downloadedBytes: Long,
            val totalBytes: Long,
        ) : DownloadState()
    }

    private const val CHANNEL_COMPLETE_ID = "sms_sender_update"
    private const val CHANNEL_COMPLETE_NAME = "应用更新"
    private const val CHANNEL_PROGRESS_ID = "sms_sender_update_progress"
    private const val CHANNEL_PROGRESS_NAME = "更新下载进度"
    private const val NOTIFICATION_PROGRESS_ID = 20001
    private const val NOTIFICATION_COMPLETE_ID = 20002
    private const val BUFFER_SIZE = 16 * 1024
    private const val PROGRESS_INTERVAL_MS = 250L

    private val client: OkHttpClient = HttpClientProvider.create(
        connectTimeoutSec = 10,
        readTimeoutSec = 20,
        writeTimeoutSec = 10,
        callTimeoutSec = 0,
        followRedirects = true,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(DownloadState) -> Unit>()
    private val stateLock = Any()

    @Volatile
    private var activeState: DownloadState = DownloadState.Idle

    @Volatile
    private var activeCall: Call? = null

    @Volatile
    private var activeTag: String? = null

    @Volatile
    private var pauseRequested: Boolean = false

    fun apkFileName(tagName: String): String = "SMS-SENDER-$tagName.apk"

    fun apkFile(context: Context, tagName: String): File {
        val dir = context.applicationContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        return File(dir, apkFileName(tagName))
    }

    fun partFile(context: Context, tagName: String): File {
        val dir = context.applicationContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        return File(dir, "${apkFileName(tagName)}.part")
    }

    fun installIntent(context: Context, file: File): Intent {
        val appContext = context.applicationContext
        val uri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            file,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun openInstaller(context: Context, file: File): Boolean {
        return try {
            context.startActivity(installIntent(context, file))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun addListener(listener: (DownloadState) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (DownloadState) -> Unit) {
        listeners.remove(listener)
    }

    fun currentActiveState(): DownloadState = activeState

    fun inspectState(context: Context, info: UpdateInfo): DownloadState {
        val current = activeState
        when (current) {
            is DownloadState.Downloading -> if (current.tagName == info.tagName) return current
            is DownloadState.Verifying -> if (current.tagName == info.tagName) return current
            is DownloadState.Paused -> if (current.tagName == info.tagName) return current
            is DownloadState.Failed -> if (current.tagName == info.tagName) return current
            is DownloadState.Completed -> if (current.tagName == info.tagName && current.apkFile.exists()) {
                return current
            }
            DownloadState.Idle -> Unit
        }

        val apk = apkFile(context, info.tagName)
        if (apk.exists() && apk.length() > 0L) {
            val sizeValid = info.apkSizeBytes <= 0L || apk.length() == info.apkSizeBytes
            if (sizeValid) {
                return DownloadState.Completed(info.tagName, apk)
            }
        }

        val part = partFile(context, info.tagName)
        val meta = UpdatePreferences.getDownloadMeta(context)
        if (part.exists() && part.length() > 0L) {
            val metaCompatible = meta == null ||
                (meta.tagName == info.tagName && (info.apkDownloadUrl == null || meta.url == info.apkDownloadUrl))
            if (metaCompatible) {
                val total = maxOf(info.apkSizeBytes, meta?.totalBytes ?: 0L)
                return DownloadState.Paused(info.tagName, part.length(), total)
            }
        }

        return DownloadState.Idle
    }

    fun startOrResume(context: Context, info: UpdateInfo) {
        val apkUrl = info.apkDownloadUrl ?: return
        val appContext = context.applicationContext

        synchronized(stateLock) {
            if (activeTag == info.tagName &&
                (activeState is DownloadState.Downloading || activeState is DownloadState.Verifying)
            ) {
                return
            }
            val existingApk = apkFile(appContext, info.tagName)
            val hasCandidateApk = existingApk.exists() && existingApk.length() > 0L &&
                (info.apkSizeBytes <= 0L || existingApk.length() == info.apkSizeBytes)

            pauseRequested = false
            activeTag = info.tagName
            if (hasCandidateApk) {
                publishState(DownloadState.Verifying(info.tagName))
            } else {
                val part = partFile(appContext, info.tagName)
                val meta = UpdatePreferences.getDownloadMeta(appContext)
                if (meta != null && (meta.tagName != info.tagName || meta.url != apkUrl)) {
                    part.delete()
                }
                val initialBytes = if (part.exists()) part.length() else 0L
                val initialTotal = maxOf(
                    info.apkSizeBytes,
                    meta?.takeIf { it.tagName == info.tagName }?.totalBytes ?: 0L,
                )
                publishState(DownloadState.Downloading(info.tagName, initialBytes, initialTotal, 0L))
                UpdatePreferences.saveDownloadMeta(
                    appContext,
                    info.tagName,
                    apkUrl,
                    initialTotal,
                    info.apkSha256,
                )
                postProgressNotification(appContext, info.tagName, initialBytes, initialTotal, paused = false)
                Toast.makeText(appContext, R.string.update_download_started, Toast.LENGTH_SHORT).show()
            }
        }

        thread(name = "sms-sender-apk-download") {
            runDownloadWorker(appContext, info, apkUrl)
        }
    }

    fun pause() {
        val callToCancel: Call?
        synchronized(stateLock) {
            if (activeState !is DownloadState.Downloading) return
            pauseRequested = true
            callToCancel = activeCall
        }
        callToCancel?.cancel()
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "--"
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return ""
        return "${formatBytes(bytesPerSec)}/s"
    }

    private fun runDownloadWorker(appContext: Context, info: UpdateInfo, apkUrl: String) {
        val part = partFile(appContext, info.tagName)
        val targetApk = apkFile(appContext, info.tagName)
        targetApk.parentFile?.mkdirs()

        if (targetApk.exists() && targetApk.length() > 0L) {
            val sizeOk = info.apkSizeBytes <= 0L || targetApk.length() == info.apkSizeBytes
            if (sizeOk) {
                publishState(DownloadState.Verifying(info.tagName))
                val digestOk = info.apkSha256 == null ||
                    runCatching { computeSha256(targetApk).equals(info.apkSha256, ignoreCase = true) }
                        .getOrDefault(false)
                if (digestOk) {
                    synchronized(stateLock) {
                        activeTag = null
                    }
                    val completed = DownloadState.Completed(info.tagName, targetApk)
                    publishState(completed)
                    mainHandler.post { openInstaller(appContext, targetApk) }
                    return
                }
                targetApk.delete()
            }
        }

        var retriedFromZero = false
        var expectedTotal = maxOf(
            info.apkSizeBytes,
            UpdatePreferences.getDownloadMeta(appContext)?.takeIf { it.tagName == info.tagName }?.totalBytes ?: 0L,
        )

        try {
            cleanupOldPackages(appContext, keepTag = info.tagName)

            while (true) {
                var existingBytes = if (part.exists()) part.length() else 0L
                if (expectedTotal > 0L && existingBytes > expectedTotal) {
                    part.delete()
                    existingBytes = 0L
                }
                if (expectedTotal > 0L && existingBytes == expectedTotal) {
                    finalizeDownload(appContext, info, part, targetApk)
                    return
                }

                val requestBuilder = Request.Builder()
                    .url(apkUrl)
                    .header("User-Agent", "SMS-SENDER/${UpdateChecker.getCurrentVersionName(appContext)}")
                    .header("Accept-Encoding", "identity")
                if (existingBytes > 0L) {
                    requestBuilder.header("Range", "bytes=$existingBytes-")
                }

                val call = client.newCall(requestBuilder.build())
                synchronized(stateLock) {
                    if (pauseRequested) {
                        handlePaused(appContext, info.tagName, existingBytes, expectedTotal)
                        return
                    }
                    activeCall = call
                }

                val response = call.execute()
                response.use { resp ->
                    if (resp.code == 416) {
                        if (expectedTotal > 0L && existingBytes >= expectedTotal) {
                            finalizeDownload(appContext, info, part, targetApk)
                            return
                        }
                        if (!retriedFromZero) {
                            retriedFromZero = true
                            part.delete()
                            return@use
                        }
                        throw IOException("HTTP 416")
                    }

                    if (resp.code != 200 && resp.code != 206) {
                        val classified = ErrorTranslator.classifyHttpStatus(resp.code)
                        handleFailed(appContext, info.tagName, classified.message, existingBytes, expectedTotal)
                        return
                    }

                    val appendMode: Boolean
                    val startOffset: Long
                    if (resp.code == 206) {
                        val range = parseContentRange(resp.header("Content-Range"))
                        if (range != null && range.first == existingBytes) {
                            appendMode = true
                            startOffset = existingBytes
                            if (range.second > 0L) {
                                expectedTotal = range.second
                            }
                        } else {
                            // Offset mismatch: restart cleanly rather than corrupting the APK.
                            appendMode = false
                            startOffset = 0L
                            val contentLen = resp.body.contentLength()
                            if (contentLen > 0L) expectedTotal = contentLen
                            if (!retriedFromZero) {
                                retriedFromZero = true
                                part.delete()
                                return@use
                            }
                        }
                    } else {
                        appendMode = false
                        startOffset = 0L
                        val contentLen = resp.body.contentLength()
                        if (contentLen > 0L) expectedTotal = contentLen
                    }

                    UpdatePreferences.saveDownloadMeta(
                        appContext,
                        info.tagName,
                        apkUrl,
                        expectedTotal,
                        info.apkSha256,
                    )

                    val input = resp.body.byteStream()
                    FileOutputStream(part, appendMode).use { output ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        var downloaded = startOffset
                        var lastEmitAt = SystemClock.elapsedRealtime()
                        var lastBytes = downloaded
                        var speed = 0L

                        while (true) {
                            if (pauseRequested) {
                                output.flush()
                                handlePaused(appContext, info.tagName, downloaded, expectedTotal)
                                return
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read

                            val now = SystemClock.elapsedRealtime()
                            val dt = now - lastEmitAt
                            if (dt >= PROGRESS_INTERVAL_MS) {
                                speed = ((downloaded - lastBytes) * 1000L) / dt.coerceAtLeast(1L)
                                lastEmitAt = now
                                lastBytes = downloaded
                                publishState(DownloadState.Downloading(info.tagName, downloaded, expectedTotal, speed))
                                postProgressNotification(appContext, info.tagName, downloaded, expectedTotal, paused = false)
                            }
                        }
                        output.flush()
                        publishState(DownloadState.Downloading(info.tagName, downloaded, expectedTotal, speed))
                    }

                    val finalSize = part.length()
                    if (expectedTotal > 0L && finalSize != expectedTotal) {
                        handleFailed(
                            appContext,
                            info.tagName,
                            "下载未完整结束，可点击断点重试继续",
                            finalSize,
                            expectedTotal,
                        )
                        return
                    }

                    finalizeDownload(appContext, info, part, targetApk)
                    return
                }
            }
        } catch (throwable: Throwable) {
            val savedBytes = if (part.exists()) part.length() else 0L
            if (pauseRequested) {
                handlePaused(appContext, info.tagName, savedBytes, expectedTotal)
            } else {
                val message = ErrorTranslator.classifyNetworkError(throwable).message
                handleFailed(appContext, info.tagName, message, savedBytes, expectedTotal)
            }
        } finally {
            synchronized(stateLock) {
                activeCall = null
                if (activeState !is DownloadState.Downloading && activeState !is DownloadState.Verifying) {
                    activeTag = null
                }
            }
        }
    }

    private fun finalizeDownload(
        appContext: Context,
        info: UpdateInfo,
        part: File,
        targetApk: File,
    ) {
        publishState(DownloadState.Verifying(info.tagName))
        val expectedSha = info.apkSha256
        if (!expectedSha.isNullOrBlank()) {
            val actualSha = computeSha256(part)
            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                part.delete()
                UpdatePreferences.clearDownloadMeta(appContext)
                handleFailed(
                    appContext,
                    info.tagName,
                    appContext.getString(R.string.update_download_verify_failed),
                    0L,
                    info.apkSizeBytes,
                )
                return
            }
        }

        if (targetApk.exists()) targetApk.delete()
        val moved = part.renameTo(targetApk)
        if (!moved) {
            part.copyTo(targetApk, overwrite = true)
            part.delete()
        }
        UpdatePreferences.clearDownloadMeta(appContext)
        cancelProgressNotification(appContext)
        postInstallNotification(appContext, installIntent(appContext, targetApk))
        synchronized(stateLock) {
            activeTag = null
        }
        publishState(DownloadState.Completed(info.tagName, targetApk))
    }

    private fun handlePaused(
        appContext: Context,
        tagName: String,
        downloadedBytes: Long,
        totalBytes: Long,
    ) {
        synchronized(stateLock) {
            activeTag = null
            pauseRequested = false
        }
        publishState(DownloadState.Paused(tagName, downloadedBytes, totalBytes))
        postProgressNotification(appContext, tagName, downloadedBytes, totalBytes, paused = true)
    }

    private fun handleFailed(
        appContext: Context,
        tagName: String,
        message: String,
        downloadedBytes: Long,
        totalBytes: Long,
    ) {
        synchronized(stateLock) {
            activeTag = null
            pauseRequested = false
        }
        cancelProgressNotification(appContext)
        publishState(DownloadState.Failed(tagName, message, downloadedBytes, totalBytes))
    }

    private fun publishState(state: DownloadState) {
        activeState = state
        mainHandler.post {
            listeners.forEach { listener -> listener(state) }
        }
    }

    private fun cleanupOldPackages(appContext: Context, keepTag: String) {
        val dir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return
        val keepApk = apkFileName(keepTag)
        val keepPart = "$keepApk.part"
        dir.listFiles()?.forEach { file ->
            val name = file.name
            if (name.startsWith("SMS-SENDER-") &&
                (name.endsWith(".apk") || name.endsWith(".apk.part")) &&
                name != keepApk && name != keepPart
            ) {
                runCatching { file.delete() }
            }
        }
    }

    /** Returns Pair(startOffset, totalBytes) from header like "bytes 1024-4095/8192". */
    private fun parseContentRange(header: String?): Pair<Long, Long>? {
        val raw = header?.trim() ?: return null
        if (!raw.startsWith("bytes ", ignoreCase = true)) return null
        val spec = raw.substring(6).trim()
        val rangePart = spec.substringBefore("/")
        val totalPart = spec.substringAfter("/", "*")
        val start = rangePart.substringBefore("-").trim().toLongOrNull() ?: return null
        val total = if (totalPart == "*") -1L else (totalPart.trim().toLongOrNull() ?: -1L)
        return start to total
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(BUFFER_SIZE)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        val bytes = digest.digest()
        val hex = CharArray(bytes.size * 2)
        val alphabet = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hex[i * 2] = alphabet[v ushr 4]
            hex[i * 2 + 1] = alphabet[v and 0x0F]
        }
        return String(hex)
    }

    private fun ensureChannels(appContext: Context) {
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PROGRESS_ID,
                CHANNEL_PROGRESS_NAME,
                NotificationManager.IMPORTANCE_LOW,
            ).apply { setShowBadge(false) },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_COMPLETE_ID,
                CHANNEL_COMPLETE_NAME,
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
    }

    private fun postProgressNotification(
        appContext: Context,
        tagName: String,
        downloaded: Long,
        total: Long,
        paused: Boolean,
    ) {
        runCatching {
            ensureChannels(appContext)
            val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
            val contentText = if (paused) {
                if (total > 0L) "已暂停 $pct% · ${formatBytes(downloaded)} / ${formatBytes(total)}"
                else "已暂停 · ${formatBytes(downloaded)}"
            } else {
                if (total > 0L) "$pct% · ${formatBytes(downloaded)} / ${formatBytes(total)}"
                else "已下载 ${formatBytes(downloaded)}"
            }
            val openAppIntent = Intent(appContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pendingIntent = PendingIntent.getActivity(
                appContext,
                NOTIFICATION_PROGRESS_ID,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(appContext, CHANNEL_PROGRESS_ID)
                .setSmallIcon(R.drawable.ic_stat_sms)
                .setColor(ContextCompat.getColor(appContext, R.color.aurora_accent))
                .setContentTitle("SMS-SENDER $tagName")
                .setContentText(contentText)
                .setProgress(100, pct, !paused && total <= 0L)
                .setOngoing(!paused)
                .setOnlyAlertOnce(true)
                .setContentIntent(pendingIntent)
                .build()
            NotificationManagerCompat.from(appContext).notify(NOTIFICATION_PROGRESS_ID, notification)
        }
    }

    private fun cancelProgressNotification(appContext: Context) {
        runCatching {
            NotificationManagerCompat.from(appContext).cancel(NOTIFICATION_PROGRESS_ID)
        }
    }

    private fun postInstallNotification(appContext: Context, install: Intent) {
        runCatching {
            ensureChannels(appContext)
            val pendingIntent = PendingIntent.getActivity(
                appContext,
                NOTIFICATION_COMPLETE_ID,
                install,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(appContext, CHANNEL_COMPLETE_ID)
                .setSmallIcon(R.drawable.ic_stat_sms)
                .setColor(ContextCompat.getColor(appContext, R.color.aurora_accent))
                .setContentTitle(appContext.getString(R.string.update_download_complete_title))
                .setContentText(appContext.getString(R.string.update_download_complete_text))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(appContext).notify(NOTIFICATION_COMPLETE_ID, notification)
        }
    }
}
