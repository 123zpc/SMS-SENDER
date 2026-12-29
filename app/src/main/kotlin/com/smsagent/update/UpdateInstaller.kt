package com.smsagent.update

import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.smsagent.R
import java.io.File
import java.util.Collections

/**
 * 应用内更新安装：用 DownloadManager 下载 APK，下载完成后弹出系统安装界面。
 * 同包名、同签名升级时 Android 保留全部数据（配置、数据库、权限），直接替换。
 *
 * 两个坑：
 * - 下载完成后如果 App 在后台，直接 startActivity 会被系统拦截（后台启动限制），
 *   安装界面弹不出来。所以完成时除了直接弹一次，还发一条“下载完成，点击安装”
 *   的通知，点它就能装。
 * - 下载进度原来只在系统通知栏，弹框里没有进度条。现在 downloadAndInstall 返回
 *   下载 id，调用方轮询 queryProgress() 更新弹框里的进度条。
 */
object UpdateInstaller {

    private const val CHANNEL_ID = "sms_sender_update"
    private const val CHANNEL_NAME = "应用更新"

    // 已弹出过安装界面的下载 id：弹框轮询和下载完成接收器都可能触发，只弹一次。
    private val installFiredIds = Collections.synchronizedSet(mutableSetOf<Long>())

    fun apkFile(context: Context, fileName: String): File {
        return File(
            context.applicationContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
            fileName,
        )
    }

    /** 系统安装界面的 intent（FileProvider URI + 安装类型）。 */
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

    /** 弹出系统安装界面，返回是否成功调起。 */
    fun openInstaller(context: Context, file: File): Boolean {
        return try {
            context.startActivity(installIntent(context, file))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun markInstallFired(downloadId: Long) {
        installFiredIds.add(downloadId)
    }

    fun isInstallFired(downloadId: Long): Boolean = installFiredIds.contains(downloadId)

    fun downloadAndInstall(context: Context, url: String, fileName: String): Long {
        val appContext = context.applicationContext
        val file = apkFile(appContext, fileName)
        if (file.exists()) file.delete()

        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle("SMS-SENDER $fileName")
            .setDescription(appContext.getString(R.string.update_downloading))
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationUri(Uri.fromFile(file))
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)
        val downloadManager =
            appContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val downloadId = downloadManager.enqueue(request)

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1) != downloadId) {
                    return
                }
                try {
                    appContext.unregisterReceiver(this)
                } catch (_: Exception) {
                }
                // 弹框轮询已经弹出过安装界面时，不重复弹。
                if (isInstallFired(downloadId)) return
                val install = installIntent(appContext, file)
                var directOk = false
                try {
                    appContext.startActivity(install)
                    directOk = true
                } catch (_: Exception) {
                }
                if (directOk) markInstallFired(downloadId)
                // 后台启动被拦截时不抛异常，安装界面直接没了；补一条点按安装的通知兜底。
                postInstallNotification(appContext, install, downloadId)
                if (!directOk) {
                    Toast.makeText(
                        appContext,
                        R.string.update_install_open_failed,
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            appContext.registerReceiver(receiver, filter)
        }
        Toast.makeText(
            appContext,
            R.string.update_download_started,
            Toast.LENGTH_SHORT,
        ).show()
        return downloadId
    }

    /** 返回 (已下载字节, 总字节, DownloadManager 状态)，找不到该下载时返回 null。 */
    fun queryProgress(context: Context, downloadId: Long): Triple<Long, Long, Int>? {
        val downloadManager =
            context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                ?: return null
        val cursor = downloadManager.query(
            DownloadManager.Query().setFilterById(downloadId),
        ) ?: return null
        cursor.use {
            if (!it.moveToFirst()) return null
            val downloaded = it.getLong(
                it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
            )
            val total = it.getLong(
                it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
            )
            val status = it.getInt(
                it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS),
            )
            return Triple(downloaded, total, status)
        }
    }

    private fun postInstallNotification(
        appContext: Context,
        install: Intent,
        downloadId: Long,
    ) {
        try {
            val notificationManager =
                appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            notificationManager.createNotificationChannel(channel)
            val pendingIntent = PendingIntent.getActivity(
                appContext,
                downloadId.toInt(),
                install,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_sms)
                .setColor(ContextCompat.getColor(appContext, R.color.aurora_accent))
                .setContentTitle(appContext.getString(R.string.update_download_complete_title))
                .setContentText(appContext.getString(R.string.update_download_complete_text))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(appContext).notify(downloadId.toInt(), notification)
        } catch (_: Exception) {
        }
    }
}
