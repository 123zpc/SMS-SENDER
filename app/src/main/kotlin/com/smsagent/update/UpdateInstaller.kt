package com.smsagent.update

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.widget.Toast
import androidx.core.content.FileProvider
import com.smsagent.R
import java.io.File

/**
 * 应用内更新安装：用 DownloadManager 下载 APK，下载完成后直接弹出系统安装界面。
 * 同包名、同签名升级时 Android 保留全部数据（配置、数据库、权限），直接替换。
 */
object UpdateInstaller {

    fun downloadAndInstall(context: Context, url: String, fileName: String) {
        val appContext = context.applicationContext
        val file = File(
            appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
            fileName,
        )
        if (file.exists()) file.delete()

        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle("SMS-SENDER $fileName")
            .setDescription(appContext.getString(R.string.update_downloading))
            .setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED,
            )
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
                val uri = FileProvider.getUriForFile(
                    appContext,
                    "${appContext.packageName}.fileprovider",
                    file,
                )
                val install = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                try {
                    appContext.startActivity(install)
                } catch (_: Exception) {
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
    }
}
