package com.smsagent.util

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.smsagent.ui.AuroraDialogs
import com.smsagent.ui.Haptics
import java.lang.ref.WeakReference

/**
 * Android helper around [RuntimePermissionPolicy] that persists permanently denied
 * permissions, detects suppressed system dialogs, guides users through Android 15+
 * Restricted Settings for sideloaded SMS permissions, and routes cleanly to system settings.
 */
object RuntimePermissionHelper {

    private const val PREFS_NAME = "sms_agent_permission_prefs"
    private const val KEY_PERMANENTLY_DENIED = "permanently_denied_perms"

    private var activeGuideDialogRef: WeakReference<AlertDialog>? = null

    data class PendingRequest(
        val requestCode: Int,
        val permissions: List<String>,
        val userInitiated: Boolean,
        val requestedAtElapsedMs: Long,
    )

    fun requestOrOpenSettings(
        activity: Activity,
        permissions: List<String>,
        requestCode: Int,
        userInitiated: Boolean,
    ): PendingRequest? {
        val distinct = permissions.distinct()
        val grantedNow = distinct.filter {
            activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
        val missing = distinct.filter {
            activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }

        val currentDenied = readPermanentlyDenied(activity)
        if (grantedNow.isNotEmpty()) {
            val pruned = RuntimePermissionPolicy.clearPermissions(currentDenied, grantedNow)
            if (pruned.size != currentDenied.size) {
                writePermanentlyDenied(activity, pruned)
            }
        }
        if (missing.isEmpty()) return null

        val permanentlyDenied = RuntimePermissionPolicy.clearPermissions(currentDenied, grantedNow)
        if (
            RuntimePermissionPolicy.shouldOpenSettingsDirectly(
                missingPermissions = missing,
                userInitiated = userInitiated,
                permanentlyDenied = permanentlyDenied,
                shouldShowRationale = { activity.shouldShowRequestPermissionRationale(it) },
            )
        ) {
            routeToSettingsOrGuide(activity, missing)
            return null
        }

        activity.requestPermissions(missing.toTypedArray(), requestCode)
        return PendingRequest(
            requestCode = requestCode,
            permissions = missing,
            userInitiated = userInitiated,
            requestedAtElapsedMs = SystemClock.elapsedRealtime(),
        )
    }

    /**
     * Updates permanent-denial tracking and opens the restricted-settings guide or
     * system settings when Android silently suppressed the permission dialog.
     *
     * @return true if a guide dialog or system settings screen was shown during this callback.
     */
    fun handleResult(
        activity: Activity,
        pending: PendingRequest?,
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ): Boolean {
        if (permissions.isEmpty()) return false

        val permList = permissions.toList()
        val grantedList = permList.indices.map { i ->
            grantResults.getOrNull(i) == PackageManager.PERMISSION_GRANTED
        }
        val updatedDenied = RuntimePermissionPolicy.updatePermanentlyDenied(
            current = readPermanentlyDenied(activity),
            permissions = permList,
            granted = grantedList,
            shouldShowRationale = { activity.shouldShowRequestPermissionRationale(it) },
        )
        writePermanentlyDenied(activity, updatedDenied)

        if (pending != null && pending.requestCode == requestCode) {
            val deniedPerms = permList.filterIndexed { i, _ -> !grantedList[i] }
            val elapsedMs = (SystemClock.elapsedRealtime() - pending.requestedAtElapsedMs).coerceAtLeast(0L)
            when (
                RuntimePermissionPolicy.evaluateDeniedResult(
                    userInitiated = pending.userInitiated,
                    deniedPermissions = deniedPerms,
                    elapsedMs = elapsedMs,
                    shouldShowRationaleAfter = { activity.shouldShowRequestPermissionRationale(it) },
                )
            ) {
                RuntimePermissionPolicy.ResultAction.OPEN_SETTINGS_NOW -> {
                    routeToSettingsOrGuide(activity, deniedPerms)
                    return true
                }
                RuntimePermissionPolicy.ResultAction.HINT_RETRY_FOR_SETTINGS -> {
                    Toast.makeText(
                        activity,
                        "未获得授权，再次点击可前往系统设置手动开启",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                RuntimePermissionPolicy.ResultAction.NONE -> Unit
            }
        }
        return false
    }

    fun openAppPermissionSettings(
        activity: Activity,
        permissions: List<String> = emptyList(),
    ) {
        if (permissions.isNotEmpty()) {
            val message = when {
                Manifest.permission.READ_SMS in permissions ||
                    Manifest.permission.RECEIVE_SMS in permissions ->
                    "请在系统权限管理中开启短信权限"
                Manifest.permission.POST_NOTIFICATIONS in permissions ->
                    "请在系统权限管理中开启通知权限"
                else ->
                    "请在系统权限管理中开启所需权限"
            }
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        }
        if (MiuiPermissionHelper.isMiuiDevice()) {
            MiuiPermissionHelper.openPermissionEditor(activity)
            return
        }
        openStandardAppDetails(activity)
    }

    private fun routeToSettingsOrGuide(
        activity: Activity,
        permissions: List<String>,
    ) {
        if (RuntimePermissionPolicy.needsRestrictedSmsGuide(Build.VERSION.SDK_INT, permissions)) {
            showRestrictedSmsGuideDialog(activity, permissions)
        } else {
            clearPermanentlyDenied(activity, permissions)
            openAppPermissionSettings(activity, permissions)
        }
    }

    private fun showRestrictedSmsGuideDialog(
        activity: Activity,
        permissions: List<String>,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (activeGuideDialogRef?.get()?.isShowing == true) return

        val dialog = AuroraDialogs.builder(activity)
            .setTitle("需要手动开启短信权限")
            .setMessage(
                "Android 15 及以上系统对非应用商店安装的应用启用了「受限设置」，无法直接弹出短信授权框。\n\n" +
                    "请按以下步骤开启：\n" +
                    "1. 点击下方「前往应用信息」\n" +
                    "2. 若权限里的「短信」灰显或提示受限，先点应用信息页右上角 ⋮（或页面底部）开启「允许受限设置」\n" +
                    "3. 再进入「权限」→「短信」→ 选择「允许」",
            )
            .setPositiveButton("前往应用信息") { _, _ ->
                Haptics.tick(activity)
                clearPermanentlyDenied(activity, permissions)
                openStandardAppDetails(activity)
            }
            .setNegativeButton("取消") { _, _ ->
                Haptics.tick(activity)
            }
            .create()

        dialog.setOnDismissListener {
            activeGuideDialogRef = null
        }

        activeGuideDialogRef = WeakReference(dialog)
        runCatching {
            dialog.show()
            AuroraDialogs.style(dialog, activity)
        }
    }

    private fun openStandardAppDetails(activity: Activity) {
        runCatching {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:${activity.packageName}"))
            activity.startActivity(intent)
        }
    }

    private fun clearPermanentlyDenied(
        context: Context,
        permissions: Collection<String>,
    ) {
        val current = readPermanentlyDenied(context)
        val cleared = RuntimePermissionPolicy.clearPermissions(current, permissions)
        if (cleared.size != current.size) {
            writePermanentlyDenied(context, cleared)
        }
    }

    private fun readPermanentlyDenied(context: Context): Set<String> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_PERMANENTLY_DENIED, null)
        return raw?.toSet().orEmpty()
    }

    private fun writePermanentlyDenied(context: Context, values: Set<String>) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_PERMANENTLY_DENIED, values.toSet())
            .apply()
    }
}
