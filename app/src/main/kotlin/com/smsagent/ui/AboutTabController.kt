package com.smsagent.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.smsagent.R
import com.smsagent.notification.AppNotificationListenerService
import com.smsagent.state.AgentStateStore
import com.smsagent.state.ConfigBackupManager
import com.smsagent.state.EventLogStore
import com.smsagent.state.LogCodes
import com.smsagent.update.UpdateCheckResult
import com.smsagent.update.UpdateChecker
import com.smsagent.update.UpdateDialogController
import com.smsagent.update.UpdateInfo
import com.smsagent.update.UpdateInstaller
import com.smsagent.update.UpdatePreferences
import com.smsagent.util.BatteryOptimizationHelper
import com.smsagent.util.MiuiPermissionHelper
import com.smsagent.util.TimeFormatter

/**
 * Manages Tab 3 (About & Permissions & Updates): runtime/OEM permissions,
 * app notification forwarding settings, theme/haptics, update checker/installer UI,
 * and JSON config backup/restore (with plaintext credential export confirmation).
 */
class AboutTabController(
    private val activity: AppCompatActivity,
    private val runtimePermissionsRequestCode: Int,
    private val requestExportConfigCode: Int,
    private val requestImportConfigCode: Int,
    private val hasReceiveSmsPermission: () -> Boolean,
    private val hasReadSmsPermission: () -> Boolean,
    private val hasPostNotificationsPermission: () -> Boolean,
    private val onOpenAppSettings: () -> Unit,
    private val onOpenMiuiSettings: () -> Unit,
    private val onConfigImported: () -> Unit,
) {

    private lateinit var aboutContentColumn: ViewGroup
    private lateinit var permReceiveSmsRow: View
    private lateinit var permReceiveSmsBadge: TextView
    private lateinit var permReadSmsRow: View
    private lateinit var permReadSmsBadge: TextView
    private lateinit var permNotificationsRow: View
    private lateinit var permNotificationsClickRow: View
    private lateinit var permNotificationsBadge: TextView
    private lateinit var permNotificationListenerRow: View
    private lateinit var permNotificationListenerInfoBtn: ImageButton
    private lateinit var permNotificationListenerBadge: TextView
    private lateinit var notificationForwardRow: View
    private lateinit var notificationForwardInfoBtn: ImageButton
    private lateinit var notificationForwardSwitch: Switch
    private lateinit var notificationAppsRow: View
    private lateinit var notificationAppsValue: TextView
    private lateinit var batteryOptRow: View
    private lateinit var batteryOptInfoBtn: ImageButton
    private lateinit var batteryOptBadge: TextView
    private lateinit var autoStartRow: View
    private lateinit var autoStartInfoBtn: ImageButton
    private lateinit var romBatteryPolicyContainer: View
    private lateinit var romBatteryPolicyRow: View
    private lateinit var romBatteryPolicyInfoBtn: ImageButton
    private lateinit var miuiSmsPermissionCard: View
    private lateinit var openMiuiRow: View
    private lateinit var miuiAboutInfoBtn: ImageButton
    private lateinit var miuiNotificationSmsValue: TextView
    private lateinit var themeSegmented: AuroraSegmentedControl
    private lateinit var appVersionText: TextView
    private lateinit var checkUpdateRow: View
    private lateinit var updateCheckSpinner: ProgressBar
    private lateinit var updateStatusBadge: TextView
    private lateinit var autoCheckUpdateRow: View
    private lateinit var autoCheckUpdateSwitch: Switch
    private lateinit var hapticsRow: View
    private lateinit var hapticsSwitch: Switch
    private lateinit var configBackupRow: View
    private lateinit var configBackupInfoBtn: ImageButton
    private lateinit var githubRow: View

    private var suppressNotifSwitchCallback: Boolean = false
    private var isCheckingUpdate: Boolean = false
    private var latestAvailableUpdate: UpdateInfo? = null
    private val updateDownloadListener: (UpdateInstaller.DownloadState) -> Unit = { state ->
        if (!activity.isFinishing && !activity.isDestroyed) {
            renderUpdateDownloadState(state)
        }
    }

    fun bindViews() {
        aboutContentColumn = activity.findViewById(R.id.aboutContentColumn)
        permReceiveSmsRow = activity.findViewById(R.id.permReceiveSmsRow)
        permReceiveSmsBadge = activity.findViewById(R.id.permReceiveSmsBadge)
        permReadSmsRow = activity.findViewById(R.id.permReadSmsRow)
        permReadSmsBadge = activity.findViewById(R.id.permReadSmsBadge)
        permNotificationsRow = activity.findViewById(R.id.permNotificationsRow)
        permNotificationsClickRow = activity.findViewById(R.id.permNotificationsClickRow)
        permNotificationsBadge = activity.findViewById(R.id.permNotificationsBadge)
        permNotificationListenerRow = activity.findViewById(R.id.permNotificationListenerRow)
        permNotificationListenerInfoBtn = activity.findViewById(R.id.permNotificationListenerInfoBtn)
        permNotificationListenerBadge = activity.findViewById(R.id.permNotificationListenerBadge)
        notificationForwardRow = activity.findViewById(R.id.notificationForwardRow)
        notificationForwardInfoBtn = activity.findViewById(R.id.notificationForwardInfoBtn)
        notificationForwardSwitch = activity.findViewById(R.id.notificationForwardSwitch)
        notificationAppsRow = activity.findViewById(R.id.notificationAppsRow)
        notificationAppsValue = activity.findViewById(R.id.notificationAppsValue)
        batteryOptRow = activity.findViewById(R.id.batteryOptRow)
        batteryOptInfoBtn = activity.findViewById(R.id.batteryOptInfoBtn)
        batteryOptBadge = activity.findViewById(R.id.batteryOptBadge)
        autoStartRow = activity.findViewById(R.id.autoStartRow)
        autoStartInfoBtn = activity.findViewById(R.id.autoStartInfoBtn)
        romBatteryPolicyContainer = activity.findViewById(R.id.romBatteryPolicyContainer)
        romBatteryPolicyRow = activity.findViewById(R.id.romBatteryPolicyRow)
        romBatteryPolicyInfoBtn = activity.findViewById(R.id.romBatteryPolicyInfoBtn)
        miuiSmsPermissionCard = activity.findViewById(R.id.miuiSmsPermissionCard)
        openMiuiRow = activity.findViewById(R.id.openMiuiRow)
        miuiAboutInfoBtn = activity.findViewById(R.id.miuiAboutInfoBtn)
        miuiNotificationSmsValue = activity.findViewById(R.id.miuiNotificationSmsValue)
        themeSegmented = activity.findViewById(R.id.themeSegmented)
        appVersionText = activity.findViewById(R.id.appVersionText)
        checkUpdateRow = activity.findViewById(R.id.checkUpdateRow)
        updateCheckSpinner = activity.findViewById(R.id.updateCheckSpinner)
        updateStatusBadge = activity.findViewById(R.id.updateStatusBadge)
        autoCheckUpdateRow = activity.findViewById(R.id.autoCheckUpdateRow)
        autoCheckUpdateSwitch = activity.findViewById(R.id.autoCheckUpdateSwitch)
        hapticsRow = activity.findViewById(R.id.hapticsRow)
        hapticsSwitch = activity.findViewById(R.id.hapticsSwitch)
        configBackupRow = activity.findViewById(R.id.configBackupRow)
        configBackupInfoBtn = activity.findViewById(R.id.configBackupInfoBtn)
        githubRow = activity.findViewById(R.id.githubRow)
    }

    fun setup() {
        val currentVersion = UpdateChecker.getCurrentVersionName(activity)
        appVersionText.text = "v$currentVersion"

        permReceiveSmsRow.setOnClickListener {
            Haptics.tick(activity)
            if (!hasReceiveSmsPermission()) {
                activity.requestPermissions(
                    arrayOf(Manifest.permission.RECEIVE_SMS),
                    runtimePermissionsRequestCode,
                )
            } else {
                onOpenAppSettings()
            }
        }
        permReadSmsRow.setOnClickListener {
            Haptics.tick(activity)
            if (!hasReadSmsPermission()) {
                activity.requestPermissions(
                    arrayOf(Manifest.permission.READ_SMS),
                    runtimePermissionsRequestCode,
                )
            } else {
                onOpenAppSettings()
            }
        }
        MotionUtils.attachPressSpring(permReceiveSmsRow, pressedScale = 0.988f)
        MotionUtils.attachPressSpring(permReadSmsRow, pressedScale = 0.988f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permNotificationsRow.visibility = View.VISIBLE
            permNotificationsClickRow.setOnClickListener {
                Haptics.tick(activity)
                if (!hasPostNotificationsPermission()) {
                    activity.requestPermissions(
                        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                        runtimePermissionsRequestCode,
                    )
                } else {
                    onOpenAppSettings()
                }
            }
            MotionUtils.attachPressSpring(permNotificationsClickRow, pressedScale = 0.988f)
        }
        if (MiuiPermissionHelper.isMiuiDevice()) {
            miuiSmsPermissionCard.visibility = View.VISIBLE
            openMiuiRow.setOnClickListener {
                Haptics.tick(activity)
                onOpenMiuiSettings()
            }
            // 整张卡都能点：只绑内层行时，点卡片上半部分（标题区）没反应。
            miuiSmsPermissionCard.setOnClickListener {
                Haptics.tick(activity)
                onOpenMiuiSettings()
            }
            MotionUtils.attachPressSpring(openMiuiRow, pressedScale = 0.988f)
        }

        autoCheckUpdateSwitch.isChecked = UpdatePreferences.isAutoCheckEnabled(activity)
        autoCheckUpdateSwitch.setOnCheckedChangeListener { _, isChecked ->
            Haptics.toggle(activity, isChecked)
            UpdatePreferences.setAutoCheckEnabled(activity, isChecked)
        }
        autoCheckUpdateRow.setOnClickListener { autoCheckUpdateSwitch.toggle() }

        hapticsSwitch.isChecked = Haptics.isEnabled(activity)
        hapticsSwitch.setOnCheckedChangeListener { _, isChecked ->
            Haptics.setEnabled(activity, isChecked)
            if (isChecked) Haptics.toggle(activity, true)
        }
        hapticsRow.setOnClickListener { hapticsSwitch.toggle() }

        // 外观：主题切换（跟随系统 / 浅色 / 深色），切完重建页面生效。
        themeSegmented.setItems(
            labels = listOf(
                activity.getString(R.string.theme_system),
                activity.getString(R.string.theme_light),
                activity.getString(R.string.theme_dark),
            ),
            selectedIndex = themeModeToIndex(ThemePreferences.getThemeMode(activity)),
        )
        themeSegmented.onItemSelected = { index ->
            applyThemeMode(indexToThemeMode(index))
        }

        checkUpdateRow.setOnClickListener {
            Haptics.tick(activity)
            val cached = latestAvailableUpdate
            val active = UpdateInstaller.currentActiveState()
            when {
                cached != null && !isCheckingUpdate ->
                    showUpdateDialog(cached, isManual = true)
                active is UpdateInstaller.DownloadState.Completed && active.apkFile.exists() ->
                    UpdateInstaller.openInstaller(activity, active.apkFile)
                else ->
                    performUpdateCheck(isManual = true)
            }
        }
        MotionUtils.attachPressSpring(checkUpdateRow, pressedScale = 0.988f)

        batteryOptRow.setOnClickListener {
            Haptics.tick(activity)
            BatteryOptimizationHelper.requestIgnoreBatteryOptimizations(activity)
        }
        autoStartRow.setOnClickListener {
            Haptics.tick(activity)
            BatteryOptimizationHelper.openRomAutoStartSettings(activity)
        }
        AuroraDialogs.bindInfoButton(miuiAboutInfoBtn, "通知类短信（MIUI）") {
            "小米 / MIUI / HyperOS 设备默认会拦截验证码、服务提醒等通知类短信，需开启「通知类短信」权限后才能完整接收并自动转发。"
        }
        AuroraDialogs.bindInfoButton(batteryOptInfoBtn, "忽略电池优化") {
            "将本应用加入系统 Doze 省电白名单，防止息屏或长时间待机后系统暂停后台短信监听与转发。"
        }
        AuroraDialogs.bindInfoButton(autoStartInfoBtn, "开机自启动") {
            "跳转至系统自启动管理页面，建议允许本应用开机自启动，确保手机重启后能自动恢复短信监听与转发。"
        }
        MotionUtils.attachPressSpring(batteryOptRow, pressedScale = 0.988f)
        MotionUtils.attachPressSpring(autoStartRow, pressedScale = 0.988f)

        if (BatteryOptimizationHelper.hasDedicatedBatteryPolicyPage()) {
            romBatteryPolicyContainer.visibility = View.VISIBLE
            romBatteryPolicyRow.setOnClickListener {
                Haptics.tick(activity)
                BatteryOptimizationHelper.openRomBatteryPolicySettings(activity)
            }
            AuroraDialogs.bindInfoButton(romBatteryPolicyInfoBtn, "后台省电策略") {
                "独立于原生 Doze 电池白名单，部分国产系统（如小米 / OPPO / vivo / 华为 / 荣耀 / 三星）还会单独限制后台耗电。建议在此将本应用设为「无限制」，避免息屏后被系统清理。"
            }
            MotionUtils.attachPressSpring(romBatteryPolicyRow, pressedScale = 0.988f)
        }

        permNotificationListenerRow.setOnClickListener {
            Haptics.tick(activity)
            AppNotificationListenerService.openNotificationAccessSettings(activity)
        }
        AuroraDialogs.bindInfoButton(permNotificationListenerInfoBtn, "应用通知使用权") {
            "开启后，本应用可读取你在下方勾选的第三方应用通知，并交给自定义脚本或 Webhook 模板转发。未勾选的应用通知不会被读取或记录。"
        }
        MotionUtils.attachPressSpring(permNotificationListenerRow, pressedScale = 0.988f)

        notificationForwardSwitch.isChecked = AgentStateStore.isNotificationForwardEnabled(activity)
        notificationForwardSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressNotifSwitchCallback) return@setOnCheckedChangeListener
            if (isChecked && !AppNotificationListenerService.isNotificationAccessGranted(activity)) {
                Haptics.error(activity)
                suppressNotifSwitchCallback = true
                notificationForwardSwitch.isChecked = false
                suppressNotifSwitchCallback = false
                val dialog = AuroraDialogs.builder(activity)
                    .setTitle("需要「应用通知使用权」")
                    .setMessage("开启转发应用通知前，请先在系统设置中授予 SMS-SENDER 通知使用权限。")
                    .setPositiveButton("去开启") { _, _ ->
                        Haptics.tick(activity)
                        AppNotificationListenerService.openNotificationAccessSettings(activity)
                    }
                    .setNegativeButton("暂不") { _, _ ->
                        Haptics.tick(activity)
                    }
                    .show()
                AuroraDialogs.style(dialog, activity)
                return@setOnCheckedChangeListener
            }
            Haptics.toggle(activity, isChecked)
            AgentStateStore.setNotificationForwardEnabled(activity, isChecked)
            if (isChecked && AgentStateStore.getNotificationAllowedPackages(activity).isEmpty()) {
                Toast.makeText(activity, "请继续在「监听应用范围」中勾选要转发的应用", Toast.LENGTH_SHORT).show()
            }
        }
        notificationForwardRow.setOnClickListener { notificationForwardSwitch.toggle() }
        AuroraDialogs.bindInfoButton(notificationForwardInfoBtn, "转发应用通知") {
            "开启后，仅转发「监听应用范围」内已勾选应用的通知（自动跳过常驻通知与前台服务通知）。在自定义脚本中可通过 sms.type === \"notification\" 或编写 onNotification(msg, ctx) 单独处理。"
        }
        notificationAppsRow.setOnClickListener {
            Haptics.tick(activity)
            AppNotificationPickerDialog.show(activity) { count ->
                render()
                Toast.makeText(activity, "已更新监听应用（共 $count 个）", Toast.LENGTH_SHORT).show()
            }
        }
        MotionUtils.attachPressSpring(notificationAppsRow, pressedScale = 0.988f)

        configBackupRow.setOnClickListener {
            Haptics.tick(activity)
            showConfigBackupDialog()
        }
        AuroraDialogs.bindInfoButton(configBackupInfoBtn, "配置备份与导入") {
            "将 Webhook 模板、自定义脚本、转发模式、通知转发开关与已选应用范围、主题/触感等设置导出为 JSON 文件，卸载重装或换机时可一键恢复。"
        }
        MotionUtils.attachPressSpring(configBackupRow, pressedScale = 0.988f)

        githubRow.setOnClickListener {
            Haptics.tick(activity)
            openUrl(UpdateChecker.REPO_URL)
        }
        MotionUtils.attachPressSpring(githubRow, pressedScale = 0.988f)
    }

    fun onStart() {
        UpdateInstaller.addListener(updateDownloadListener)
        renderUpdateDownloadState(
            latestAvailableUpdate?.let { UpdateInstaller.inspectState(activity, it) }
                ?: UpdateInstaller.currentActiveState(),
        )
    }

    fun onStop() {
        UpdateInstaller.removeListener(updateDownloadListener)
    }

    fun maybeAutoCheckUpdate() {
        if (UpdatePreferences.shouldAutoCheckNow(activity)) {
            performUpdateCheck(isManual = false)
        }
    }

    fun animateIn() {
        MotionUtils.staggerReveal(aboutContentColumn, 32L)
    }

    fun render() {
        applyPermissionBadge(permReceiveSmsBadge, hasReceiveSmsPermission())
        applyPermissionBadge(permReadSmsBadge, hasReadSmsPermission())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            applyPermissionBadge(permNotificationsBadge, hasPostNotificationsPermission())
        }
        val notifAccess = AppNotificationListenerService.isNotificationAccessGranted(activity)
        if (notifAccess) {
            AuroraBadges.apply(
                permNotificationListenerBadge,
                activity.getString(R.string.permission_granted),
                AuroraBadges.Tone.SUCCESS,
            )
        } else {
            AuroraBadges.apply(
                permNotificationListenerBadge,
                activity.getString(R.string.permission_denied),
                AuroraBadges.Tone.WARN,
            )
        }
        suppressNotifSwitchCallback = true
        notificationForwardSwitch.isChecked =
            notifAccess && AgentStateStore.isNotificationForwardEnabled(activity)
        suppressNotifSwitchCallback = false
        val allowedCount = AgentStateStore.getNotificationAllowedPackages(activity).size
        notificationAppsValue.text = if (allowedCount == 0) "未选择" else "已选 $allowedCount 个"
        val ignoringBattery = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(activity)
        if (ignoringBattery) {
            AuroraBadges.apply(batteryOptBadge, "已加白", AuroraBadges.Tone.SUCCESS)
        } else {
            AuroraBadges.apply(batteryOptBadge, "未加白", AuroraBadges.Tone.WARN)
        }
        if (MiuiPermissionHelper.isMiuiDevice()) {
            val granted = MiuiPermissionHelper.hasNotificationSmsPermission(activity)
            applyMiuiBadge(miuiNotificationSmsValue, granted)
        }
    }

    fun saveConfigBackupToUri(targetUri: Uri) {
        val json = runCatching { ConfigBackupManager.exportJson(activity) }.getOrNull()
        if (json.isNullOrBlank()) {
            Haptics.error(activity)
            Toast.makeText(activity, "导出配置失败", Toast.LENGTH_SHORT).show()
            return
        }
        val success = runCatching {
            activity.contentResolver.openOutputStream(targetUri)?.bufferedWriter(Charsets.UTF_8).use { writer ->
                requireNotNull(writer) { "output stream unavailable" }
                writer.write(json)
            }
        }.isSuccess
        if (success) Haptics.success(activity) else Haptics.error(activity)
        Toast.makeText(
            activity,
            if (success) "配置备份已导出" else "导出配置失败",
            Toast.LENGTH_SHORT,
        ).show()
    }

    fun readConfigBackupFromUri(sourceUri: Uri) {
        runCatching {
            val raw = activity.contentResolver.openInputStream(sourceUri)?.bufferedReader(Charsets.UTF_8).use { reader ->
                requireNotNull(reader) { "input stream unavailable" }
                reader.readText()
            }
            ConfigBackupManager.importJson(activity, raw)
        }.onSuccess { result ->
            Haptics.success(activity)
            Toast.makeText(activity, result.summary, Toast.LENGTH_LONG).show()
            if (result.themeChanged) {
                ThemePreferences.applySavedMode(activity)
                activity.recreate()
            } else {
                themeSegmented.setSelectedIndex(
                    themeModeToIndex(ThemePreferences.getThemeMode(activity)),
                    notify = false,
                )
                hapticsSwitch.isChecked = Haptics.isEnabled(activity)
                autoCheckUpdateSwitch.isChecked = UpdatePreferences.isAutoCheckEnabled(activity)
                onConfigImported()
                render()
            }
        }.onFailure { throwable ->
            Haptics.error(activity)
            Toast.makeText(
                activity,
                "导入失败：${throwable.message ?: "备份文件格式无效"}",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun applyThemeMode(mode: Int) {
        if (ThemePreferences.getThemeMode(activity) == mode) return
        ThemePreferences.setThemeMode(activity, mode)
        ThemePreferences.applySavedMode(activity)
        activity.recreate()
    }

    private fun themeModeToIndex(mode: Int): Int = when (mode) {
        ThemePreferences.MODE_LIGHT -> 1
        ThemePreferences.MODE_DARK -> 2
        else -> 0
    }

    private fun indexToThemeMode(index: Int): Int = when (index) {
        1 -> ThemePreferences.MODE_LIGHT
        2 -> ThemePreferences.MODE_DARK
        else -> ThemePreferences.MODE_SYSTEM
    }

    private fun applyPermissionBadge(badge: TextView, granted: Boolean) {
        if (granted) {
            AuroraBadges.apply(badge, activity.getString(R.string.permission_granted), AuroraBadges.Tone.SUCCESS)
        } else {
            AuroraBadges.apply(badge, activity.getString(R.string.permission_denied), AuroraBadges.Tone.DANGER)
        }
    }

    private fun applyMiuiBadge(badge: TextView, granted: Boolean?) {
        when (granted) {
            true -> AuroraBadges.apply(badge, activity.getString(R.string.permission_granted), AuroraBadges.Tone.SUCCESS)
            false -> AuroraBadges.apply(badge, activity.getString(R.string.permission_denied), AuroraBadges.Tone.WARN)
            null -> AuroraBadges.apply(badge, activity.getString(R.string.permission_unknown), AuroraBadges.Tone.NEUTRAL)
        }
    }

    private fun performUpdateCheck(isManual: Boolean) {
        if (isCheckingUpdate) return
        isCheckingUpdate = true
        updateCheckSpinner.visibility = View.VISIBLE
        updateStatusBadge.text = activity.getString(R.string.update_status_checking)
        updateStatusBadge.setTextColor(activity.getColor(R.color.aurora_text_secondary))

        val currentVersion = UpdateChecker.getCurrentVersionName(activity)
        UpdateChecker.checkAsync(activity, currentVersion) { result ->
            if (activity.isFinishing || activity.isDestroyed) return@checkAsync
            isCheckingUpdate = false
            updateCheckSpinner.visibility = View.GONE
            UpdatePreferences.markCheckedNow(activity)

            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    latestAvailableUpdate = result.info
                    renderUpdateDownloadState(UpdateInstaller.inspectState(activity, result.info))
                    EventLogStore.append(
                        activity,
                        "更新",
                        LogCodes.UPDATE_AVAILABLE,
                        "发现新版本 ${result.info.tagName}（当前 v$currentVersion）",
                    )

                    val skipped = UpdatePreferences.getSkippedTag(activity)
                    if (isManual || skipped != result.info.tagName) {
                        showUpdateDialog(result.info, isManual = isManual)
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    latestAvailableUpdate = null
                    updateStatusBadge.text = activity.getString(R.string.update_status_latest)
                    updateStatusBadge.setTextColor(activity.getColor(R.color.aurora_emerald))
                    if (isManual) {
                        Haptics.tick(activity)
                        Toast.makeText(
                            activity,
                            activity.getString(R.string.update_toast_latest, result.currentVersion),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
                is UpdateCheckResult.Error -> {
                    updateStatusBadge.text = activity.getString(R.string.update_status_failed)
                    updateStatusBadge.setTextColor(activity.getColor(R.color.aurora_rose))
                    EventLogStore.append(activity, "更新", LogCodes.ERR_UPDATE_CHECK, result.message)
                    if (isManual) {
                        Haptics.error(activity)
                        Toast.makeText(activity, result.message, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun renderUpdateDownloadState(state: UpdateInstaller.DownloadState) {
        if (!::updateStatusBadge.isInitialized || isCheckingUpdate) return
        when (state) {
            is UpdateInstaller.DownloadState.Downloading -> {
                val pct = if (state.totalBytes > 0L) {
                    ((state.downloadedBytes * 100L) / state.totalBytes).toInt().coerceIn(0, 100)
                } else {
                    0
                }
                updateStatusBadge.text = activity.getString(R.string.update_status_downloading, pct)
                updateStatusBadge.setTextColor(activity.getColor(R.color.aurora_accent))
            }
            is UpdateInstaller.DownloadState.Paused -> {
                val pct = if (state.totalBytes > 0L) {
                    ((state.downloadedBytes * 100L) / state.totalBytes).toInt().coerceIn(0, 100)
                } else {
                    0
                }
                updateStatusBadge.text = activity.getString(R.string.update_status_paused, pct)
                updateStatusBadge.setTextColor(activity.getColor(R.color.aurora_amber))
            }
            is UpdateInstaller.DownloadState.Verifying -> {
                updateStatusBadge.text = activity.getString(R.string.update_dialog_verifying)
                updateStatusBadge.setTextColor(activity.getColor(R.color.aurora_accent))
            }
            is UpdateInstaller.DownloadState.Completed -> {
                updateStatusBadge.text = activity.getString(R.string.update_status_ready_install, state.tagName)
                updateStatusBadge.setTextColor(activity.getColor(R.color.aurora_emerald))
            }
            is UpdateInstaller.DownloadState.Failed,
            UpdateInstaller.DownloadState.Idle,
            -> {
                val available = latestAvailableUpdate
                if (available != null) {
                    updateStatusBadge.text =
                        activity.getString(R.string.update_status_available, available.tagName)
                    updateStatusBadge.setTextColor(activity.getColor(R.color.aurora_accent))
                }
            }
        }
    }

    private fun showUpdateDialog(info: UpdateInfo, isManual: Boolean) {
        UpdateDialogController.show(
            activity = activity,
            info = info,
            isManual = isManual,
            onOpenUrl = { url -> openUrl(url) },
        )
    }

    private fun showConfigBackupDialog() {
        val dialog = AuroraDialogs.builder(activity)
            .setTitle("配置备份与导入")
            .setMessage("可将当前 Webhook 模板、自定义脚本、应用通知规则及偏好设置导出为 JSON 文件，或从已有备份恢复。")
            .setPositiveButton("导出配置") { _, _ ->
                Haptics.tick(activity)
                confirmExportConfigBackup()
            }
            .setNegativeButton("导入配置") { _, _ ->
                Haptics.tick(activity)
                importConfigBackup()
            }
            .setNeutralButton("取消") { _, _ ->
                Haptics.tick(activity)
            }
            .show()
        AuroraDialogs.style(dialog, activity)
    }

    private fun confirmExportConfigBackup() {
        val hasSensitiveData = AgentStateStore.getRemoteApiTemplate(activity).isNotBlank() ||
            AgentStateStore.getCustomScript(activity).isNotBlank()
        if (!hasSensitiveData) {
            exportConfigBackup()
            return
        }
        val warningDialog = AuroraDialogs.builder(activity)
            .setTitle("导出前安全提示")
            .setMessage("导出的 JSON 备份文件为明文保存，包含 Webhook 地址 / 密钥及自定义脚本源码，请妥善保管，切勿直接公开分享。")
            .setPositiveButton("继续导出") { _, _ ->
                Haptics.tick(activity)
                exportConfigBackup()
            }
            .setNegativeButton("取消") { _, _ ->
                Haptics.tick(activity)
            }
            .show()
        AuroraDialogs.style(warningDialog, activity)
    }

    private fun exportConfigBackup() {
        val timestamp = TimeFormatter.format(System.currentTimeMillis())
            .replace(" ", "_")
            .replace(":", "-")
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "sms-sender-config-$timestamp.json")
        }
        activity.startActivityForResult(intent, requestExportConfigCode)
    }

    private fun importConfigBackup() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
        }
        activity.startActivityForResult(intent, requestImportConfigCode)
    }

    private fun openUrl(url: String) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(activity, R.string.update_open_failed, Toast.LENGTH_SHORT).show()
        }
    }
}
