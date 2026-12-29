package com.smsagent.update

import android.app.Activity
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.smsagent.R
import com.smsagent.ui.AuroraDialogs
import com.smsagent.ui.Haptics

/**
 * Self-contained update dialog controller bound to [UpdateInstaller.DownloadState].
 * Prevents accidental outside-tap interruption during downloads, allows backgrounding
 * without stopping progress, supports pause/resume, and auto-launches the installer
 * when a foreground download finishes.
 */
object UpdateDialogController {

    fun show(
        activity: Activity,
        info: UpdateInfo,
        isManual: Boolean,
        onOpenUrl: (String) -> Unit,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        val metaParts = buildList {
            add("v${UpdateChecker.getCurrentVersionName(activity)} → ${info.tagName}")
            info.formattedDate()?.let { add(it) }
            info.formattedApkSize()?.let { add(it) }
        }

        val dialogView = activity.layoutInflater.inflate(R.layout.dialog_update, null)
        val titleView = dialogView.findViewById<TextView>(R.id.updateDialogTitle)
        val metaView = dialogView.findViewById<TextView>(R.id.updateDialogMeta)
        val changelogView = dialogView.findViewById<TextView>(R.id.updateDialogChangelog)
        val progressContainer = dialogView.findViewById<View>(R.id.updateProgressContainer)
        val progressBar = dialogView.findViewById<LinearProgressIndicator>(R.id.updateProgressBar)
        val progressText = dialogView.findViewById<TextView>(R.id.updateProgressText)
        val speedText = dialogView.findViewById<TextView>(R.id.updateProgressSpeedText)

        titleView.text = activity.getString(R.string.update_dialog_title, info.tagName)
        metaView.text = metaParts.joinToString(" · ")
        changelogView.text = info.changelog.ifBlank { "无更新说明" }

        val builder = AuroraDialogs.builder(activity)
            .setView(dialogView)
            .setPositiveButton(
                if (info.apkDownloadUrl != null) {
                    R.string.update_dialog_download
                } else {
                    R.string.update_dialog_open_release
                },
            ) { _, _ -> }
            .setNegativeButton(R.string.update_dialog_later) { _, _ -> }

        if (isManual && info.apkDownloadUrl != null) {
            builder.setNeutralButton(R.string.update_dialog_open_release) { _, _ ->
                Haptics.tick(activity)
                onOpenUrl(info.htmlUrl)
            }
        } else if (!isManual) {
            builder.setNeutralButton(R.string.update_dialog_skip) { _, _ ->
                Haptics.tick(activity)
                UpdatePreferences.skipTag(activity, info.tagName)
            }
        }

        val dialog = builder.show()
        AuroraDialogs.style(dialog, activity)

        val positiveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val negativeBtn = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)

        var renderedState: UpdateInstaller.DownloadState = UpdateInstaller.inspectState(activity, info)
        var autoLaunchOnComplete = renderedState is UpdateInstaller.DownloadState.Downloading ||
            renderedState is UpdateInstaller.DownloadState.Verifying

        fun formatProgressLine(downloaded: Long, total: Long): Pair<Int, String> {
            return if (total > 0L) {
                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                pct to "$pct% · ${UpdateInstaller.formatBytes(downloaded)} / ${UpdateInstaller.formatBytes(total)}"
            } else {
                0 to "已下载 ${UpdateInstaller.formatBytes(downloaded)}"
            }
        }

        fun applyState(state: UpdateInstaller.DownloadState, fromLiveUpdate: Boolean) {
            if (activity.isFinishing || activity.isDestroyed || !dialog.isShowing) return
            renderedState = state
            when (state) {
                UpdateInstaller.DownloadState.Idle -> {
                    dialog.setCanceledOnTouchOutside(true)
                    progressContainer.visibility = View.GONE
                    positiveBtn?.isEnabled = true
                    positiveBtn?.setText(
                        if (info.apkDownloadUrl != null) {
                            R.string.update_dialog_download
                        } else {
                            R.string.update_dialog_open_release
                        },
                    )
                    negativeBtn?.setText(R.string.update_dialog_later)
                }

                is UpdateInstaller.DownloadState.Downloading -> {
                    if (state.tagName != info.tagName) return
                    dialog.setCanceledOnTouchOutside(false)
                    autoLaunchOnComplete = true
                    progressContainer.visibility = View.VISIBLE
                    val (pct, line) = formatProgressLine(state.downloadedBytes, state.totalBytes)
                    progressBar.isIndeterminate = state.totalBytes <= 0L
                    if (state.totalBytes > 0L) {
                        progressBar.setProgressCompat(pct, true)
                    }
                    progressText.text = line
                    progressText.setTextColor(activity.getColor(R.color.aurora_text_secondary))
                    speedText.text = UpdateInstaller.formatSpeed(state.speedBytesPerSec)
                    speedText.setTextColor(activity.getColor(R.color.aurora_accent_dark))
                    positiveBtn?.isEnabled = true
                    positiveBtn?.setText(R.string.update_dialog_pause)
                    negativeBtn?.setText(R.string.update_dialog_background)
                }

                is UpdateInstaller.DownloadState.Paused -> {
                    if (state.tagName != info.tagName) return
                    dialog.setCanceledOnTouchOutside(true)
                    progressContainer.visibility = View.VISIBLE
                    val (pct, line) = formatProgressLine(state.downloadedBytes, state.totalBytes)
                    progressBar.isIndeterminate = false
                    progressBar.setProgressCompat(pct, false)
                    progressText.text = line
                    progressText.setTextColor(activity.getColor(R.color.aurora_amber))
                    speedText.text = activity.getString(R.string.update_download_paused)
                    speedText.setTextColor(activity.getColor(R.color.aurora_amber))
                    positiveBtn?.isEnabled = true
                    positiveBtn?.setText(R.string.update_dialog_resume)
                    negativeBtn?.setText(R.string.update_dialog_later)
                }

                is UpdateInstaller.DownloadState.Verifying -> {
                    if (state.tagName != info.tagName) return
                    dialog.setCanceledOnTouchOutside(false)
                    autoLaunchOnComplete = true
                    progressContainer.visibility = View.VISIBLE
                    progressBar.isIndeterminate = true
                    progressText.text = activity.getString(R.string.update_download_verifying)
                    progressText.setTextColor(activity.getColor(R.color.aurora_text_secondary))
                    speedText.text = ""
                    positiveBtn?.isEnabled = false
                    positiveBtn?.setText(R.string.update_dialog_verifying)
                    negativeBtn?.setText(R.string.update_dialog_background)
                }

                is UpdateInstaller.DownloadState.Failed -> {
                    if (state.tagName != info.tagName) return
                    dialog.setCanceledOnTouchOutside(true)
                    progressContainer.visibility = View.VISIBLE
                    progressBar.isIndeterminate = false
                    if (state.totalBytes > 0L) {
                        val pct = ((state.downloadedBytes * 100L) / state.totalBytes).toInt().coerceIn(0, 100)
                        progressBar.setProgressCompat(pct, false)
                    }
                    progressText.text = state.message
                    progressText.setTextColor(activity.getColor(R.color.aurora_rose))
                    speedText.text = if (state.downloadedBytes > 0L) {
                        UpdateInstaller.formatBytes(state.downloadedBytes)
                    } else {
                        ""
                    }
                    speedText.setTextColor(activity.getColor(R.color.aurora_text_tertiary))
                    positiveBtn?.isEnabled = true
                    positiveBtn?.setText(
                        if (state.downloadedBytes > 0L) {
                            R.string.update_dialog_retry_resume
                        } else {
                            R.string.update_dialog_redownload
                        },
                    )
                    negativeBtn?.setText(R.string.update_dialog_later)
                    if (fromLiveUpdate) {
                        Haptics.error(activity)
                        Toast.makeText(activity, state.message, Toast.LENGTH_SHORT).show()
                    }
                }

                is UpdateInstaller.DownloadState.Completed -> {
                    if (state.tagName != info.tagName) return
                    dialog.setCanceledOnTouchOutside(true)
                    progressContainer.visibility = View.VISIBLE
                    progressBar.isIndeterminate = false
                    progressBar.setProgressCompat(100, true)
                    progressText.text = activity.getString(R.string.update_download_completed)
                    progressText.setTextColor(activity.getColor(R.color.aurora_emerald))
                    speedText.text = UpdateInstaller.formatBytes(state.apkFile.length())
                    speedText.setTextColor(activity.getColor(R.color.aurora_emerald))
                    positiveBtn?.isEnabled = true
                    positiveBtn?.setText(R.string.update_dialog_install)
                    negativeBtn?.setText(R.string.update_dialog_later)
                    if (fromLiveUpdate && autoLaunchOnComplete) {
                        autoLaunchOnComplete = false
                        Haptics.success(activity)
                        UpdateInstaller.openInstaller(activity, state.apkFile)
                    }
                }
            }
        }

        val listener: (UpdateInstaller.DownloadState) -> Unit = { state ->
            applyState(state, fromLiveUpdate = true)
        }
        UpdateInstaller.addListener(listener)

        positiveBtn?.setOnClickListener {
            Haptics.tick(activity)
            if (info.apkDownloadUrl == null) {
                onOpenUrl(info.htmlUrl)
                dialog.dismiss()
                return@setOnClickListener
            }
            when (val current = renderedState) {
                is UpdateInstaller.DownloadState.Downloading -> {
                    UpdateInstaller.pause()
                }
                is UpdateInstaller.DownloadState.Completed -> {
                    if (!UpdateInstaller.openInstaller(activity, current.apkFile)) {
                        Haptics.error(activity)
                        Toast.makeText(
                            activity,
                            R.string.update_install_open_failed,
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
                is UpdateInstaller.DownloadState.Verifying -> Unit
                else -> {
                    UpdateInstaller.startOrResume(activity, info)
                }
            }
        }

        negativeBtn?.setOnClickListener {
            Haptics.tick(activity)
            if (renderedState is UpdateInstaller.DownloadState.Downloading ||
                renderedState is UpdateInstaller.DownloadState.Verifying
            ) {
                Toast.makeText(activity, R.string.update_toast_background, Toast.LENGTH_SHORT).show()
            }
            dialog.dismiss()
        }

        dialog.setOnCancelListener {
            if (renderedState is UpdateInstaller.DownloadState.Downloading ||
                renderedState is UpdateInstaller.DownloadState.Verifying
            ) {
                Toast.makeText(activity, R.string.update_toast_background, Toast.LENGTH_SHORT).show()
            }
        }

        dialog.setOnDismissListener {
            UpdateInstaller.removeListener(listener)
        }

        applyState(renderedState, fromLiveUpdate = false)
    }
}
