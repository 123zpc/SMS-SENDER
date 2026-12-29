package com.smsagent

import android.Manifest
import android.animation.ObjectAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import android.graphics.Rect
import android.graphics.Typeface
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.liquidglass.LiquidGlassTabBar
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.smsagent.data.SmsAgentDatabase
import com.smsagent.data.SmsForwardStatus
import com.smsagent.dispatcher.SmsDispatcher
import com.smsagent.dispatcher.SmsSource
import com.smsagent.keepalive.KeepAliveService
import com.smsagent.notification.AppNotificationListenerService
import com.smsagent.sms.IncomingSms
import com.smsagent.sms.SmsInboxHelper
import com.smsagent.state.AgentStateStore
import com.smsagent.state.ConfigBackupManager
import com.smsagent.ui.AppNotificationPickerDialog
import com.smsagent.ui.AuroraBadges
import com.smsagent.ui.AuroraDialogs
import com.smsagent.ui.AuroraSegmentedControl
import com.smsagent.ui.Haptics
import com.smsagent.state.EventLogStore
import com.smsagent.state.LogCodes
import com.smsagent.ui.AntigravityParticleView
import com.smsagent.ui.AppleLiquidGlassTabBar
import com.smsagent.ui.AuroraBackgroundView
import com.smsagent.ui.HourlyBarChartView
import com.smsagent.ui.LogFormatter
import com.smsagent.ui.MotionUtils
import com.smsagent.ui.SparklineAreaView
import com.smsagent.ui.SystemBarHelper
import com.smsagent.ui.ThemePreferences
import com.smsagent.ui.SelectableTextDialog
import com.smsagent.update.UpdateCheckResult
import com.smsagent.update.UpdateChecker
import com.smsagent.update.UpdateDialogController
import com.smsagent.update.UpdateInfo
import com.smsagent.update.UpdateInstaller
import com.smsagent.update.UpdatePreferences
import com.smsagent.observer.SmsObserver
import com.smsagent.util.BatteryOptimizationHelper
import com.smsagent.util.ClipboardHelper
import com.smsagent.util.MiuiPermissionHelper
import com.smsagent.util.TimeFormatter
import com.smsagent.worker.KeepAliveWorker
import java.util.Calendar
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    // Top bar
    private lateinit var topBarTitle: TextView
    private lateinit var statusPill: View
    private lateinit var statusPillDot: View
    private lateinit var statusPillText: TextView
    private lateinit var historyTopActions: View
    private lateinit var selectAllTextButton: TextView
    private lateinit var refreshHistoryButton: ImageButton
    private lateinit var consoleTopActions: View

    // Animated aurora horizon background
    private lateinit var auroraBackgroundView: AuroraBackgroundView
    private lateinit var antigravityParticleView: AntigravityParticleView

    // Tab containers & Liquid Glass bottom bar
    private lateinit var tabConfigContainer: View
    private lateinit var tabHistoryContainer: View
    private lateinit var tabConsoleContainer: View
    private lateinit var tabStatusContainer: View
    private lateinit var liquidGlassNavBar: AppleLiquidGlassTabBar
    private val tabLoc = IntArray(2)
    private val navLoc = IntArray(2)
    private var currentTabIndex: Int = TAB_CONFIG
    // 代码同步 tabBar 选中态时，库会触发 onTabSelected；置位期间忽略它，避免递归切页。
    private var suppressTabSelectedCallback = false

    // Tab 0: Config
    private lateinit var configContentColumn: ViewGroup
    private lateinit var configAlertBanner: View
    private lateinit var configAlertBannerText: TextView
    private lateinit var heroStatsCard: View
    private lateinit var heroOnlineDot: View
    private lateinit var todayForwardCount: TextView
    private lateinit var lastTriggerValue: TextView
    private lateinit var sparklineAreaView: SparklineAreaView
    private lateinit var successRateValue: TextView
    private lateinit var lastForwardCard: View
    private lateinit var lastForwardResultValue: TextView
    private var lastForwardRendered: String = ""
    private var forwardHapticsArmed: Boolean = false
    private lateinit var themeSegmented: AuroraSegmentedControl
    private lateinit var retryFailedBar: View
    private lateinit var retryFailedText: TextView
    private lateinit var retryFailedButton: TextView
    private lateinit var forwardConfigInfoBtn: ImageButton
    private lateinit var forwardModeSegmented: AuroraSegmentedControl
    private lateinit var webhookTemplatePanel: View
    private lateinit var customScriptPanel: View
    private lateinit var scriptEngineInfoBtn: ImageButton
    private lateinit var scriptStatusBadge: TextView
    private lateinit var scriptPreviewCard: View
    private lateinit var scriptPreviewText: TextView
    private lateinit var barkApiInputLayout: TextInputLayout
    private lateinit var barkApiInput: TextInputEditText
    private lateinit var forwardPrimaryActionButton: MaterialButton
    private lateinit var sendTestForwardButton: MaterialButton
    private lateinit var openAppSettingsRow: View
    private lateinit var appSettingsInfoBtn: ImageButton
    private lateinit var miuiQuickRow: View
    private lateinit var openMiuiQuickRow: View
    private lateinit var miuiQuickInfoBtn: ImageButton
    private lateinit var miuiQuickBadge: TextView

    // Tab 1: History
    private lateinit var historyFilterSegmented: AuroraSegmentedControl
    private lateinit var smsSearchInput: EditText
    private lateinit var smsSearchClearBtn: TextView
    private lateinit var smsRecyclerView: RecyclerView
    private lateinit var emptyStateLayout: View
    private lateinit var emptyStateText: TextView
    private lateinit var requestSmsPermissionButton: MaterialButton
    private lateinit var loadingProgress: ProgressBar
    private lateinit var selectedCountText: TextView
    private lateinit var forwardPillContainer: View
    private lateinit var ignoreSelectedButton: MaterialButton
    private lateinit var forwardSelectedButton: MaterialButton
    private lateinit var historyAdapter: SmsHistoryAdapter
    private var allSmsItems: List<SmsHistoryItem> = emptyList()
    private var visibleSmsItems: List<SmsHistoryItem> = emptyList()
    private var currentFilter: Int = FILTER_ALL
    private var currentSearchQuery: String = ""
    private var isAllSelected: Boolean = false
    private var isRetryingFailed: Boolean = false
    private var isSendingTest: Boolean = false
    private var hasLoadedSmsHistory: Boolean = false
    private var isLoadingSms: Boolean = false
    private var smsLoadLimit: Int = SMS_PAGE_SIZE
    private var hasMoreInboxSms: Boolean = false

    // Tab 2: Console
    private lateinit var logChartTotalBadge: TextView
    private lateinit var hourlyBarChartView: HourlyBarChartView
    private lateinit var consoleScroll: ScrollView
    private lateinit var consoleOutput: TextView
    private lateinit var consoleInput: EditText
    private lateinit var appendInputButton: MaterialButton
    private lateinit var refreshButton: TextView
    private lateinit var copyButton: TextView
    private lateinit var exportButton: TextView
    private lateinit var clearLogButtonConsole: TextView

    // Tab 3: About & Permissions & Updates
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
    private var suppressNotifSwitchCallback: Boolean = false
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

    // Motion & state
    private var statusDotPulse: ObjectAnimator? = null
    private var heroDotPulse: ObjectAnimator? = null
    private var isCheckingUpdate: Boolean = false
    private var latestAvailableUpdate: UpdateInfo? = null
    private val updateDownloadListener: (UpdateInstaller.DownloadState) -> Unit = { state ->
        if (!isFinishing && !isDestroyed) {
            renderUpdateDownloadState(state)
        }
    }
    private var tapDownX: Float = 0f
    private var tapDownY: Float = 0f
    private var tapDownMillis: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemePreferences.applySavedMode(this)
        super.onCreate(savedInstanceState)
        SystemBarHelper.applyEdgeToEdge(this)
        setContentView(R.layout.activity_main)

        bindViews()
        setupConfigTab()
        setupHistoryTab()
        setupConsoleTab()
        setupAboutTab()
        setupNavigation()
        setupKeyboardHandling()
        setupPulseAnimators()

        requestRequiredPermissionsIfNeeded()
        KeepAliveWorker.schedule(this)
        // 刚更新完（版本号变了）：保活服务先停再启动，通知栏图标强制重新读一次
        // 新 APK 里的图标，不用手动点刷新、不用重启手机。平时走正常启动。
        if (!KeepAliveService.refreshIfUpdated(this)) {
            KeepAliveService.start(this)
        }

        // 系统外观切换（深色/浅色）会重建 Activity；不记 tab 的话每次重建都回配置页。
        val startTab = savedInstanceState?.getInt(KEY_CURRENT_TAB, TAB_CONFIG) ?: TAB_CONFIG
        auroraBackgroundView.setTabFocus(startTab, 4, animate = false)
        switchTab(startTab, animate = false)
        loadForwardAnalytics(animateCharts = true)

        if (!hasMissingStandardPermissions()) {
            MiuiPermissionHelper.showNotificationSmsGuideIfNeeded(this)
        }

        if (UpdatePreferences.shouldAutoCheckNow(this)) {
            performUpdateCheck(isManual = false)
        }
        forwardHapticsArmed = true
    }


    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::antigravityParticleView.isInitialized) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    tapDownX = ev.x
                    tapDownY = ev.y
                    tapDownMillis = ev.eventTime
                    antigravityParticleView.onPointerMove(ev.x, ev.y)
                }
                MotionEvent.ACTION_MOVE -> {
                    antigravityParticleView.onPointerMove(ev.x, ev.y)
                }
                MotionEvent.ACTION_UP -> {
                    val slop = 18f * resources.displayMetrics.density
                    val moved = kotlin.math.hypot(
                        (ev.x - tapDownX).toDouble(),
                        (ev.y - tapDownY).toDouble(),
                    )
                    if (moved < slop && (ev.eventTime - tapDownMillis) < 260L) {
                        antigravityParticleView.onTap(ev.x, ev.y)
                    }
                    antigravityParticleView.onPointerUp()
                }
                MotionEvent.ACTION_CANCEL -> {
                    antigravityParticleView.onPointerUp()
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onStart() {
        super.onStart()
        UpdateInstaller.addListener(updateDownloadListener)
        renderUpdateDownloadState(
            latestAvailableUpdate?.let { UpdateInstaller.inspectState(this, it) }
                ?: UpdateInstaller.currentActiveState(),
        )
    }

    override fun onStop() {
        UpdateInstaller.removeListener(updateDownloadListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        auroraBackgroundView.startMotion()
        antigravityParticleView.startMotion()
        liquidGlassNavBar.enableDynamicBackground =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && MotionUtils.isAnimationEnabled()
        startPulseIfEnabled()
        if (!KeepAliveService.isRunning() && !KeepAliveService.isRefreshing()) {
            KeepAliveService.start(this)
        }
        refreshStatusIndicators()
        refreshCurrentTab(animate = false)
        loadForwardAnalytics(animateCharts = false)
        if (hasReadSmsPermission() && AgentStateStore.isForwardingConfigured(this)) {
            thread(name = "sms-resume-sweep") {
                runCatching { SmsObserver.sweepMissedMessages(this) }
            }
        }
        // 电池白名单是系统异步落盘的：刚从设置页回来时 PowerManager 可能还返回旧值，
        // 徽章会晚一会儿才变。回来时顺手约一次 1.5 秒后的复查，值变了就立即刷新。
        Handler(Looper.getMainLooper()).postDelayed({
            if (!isFinishing && !isDestroyed && currentTabIndex == TAB_ABOUT) {
                renderAboutState()
            }
        }, 1500)
    }

    override fun onPause() {
        liquidGlassNavBar.enableDynamicBackground = false
        auroraBackgroundView.pauseMotion()
        antigravityParticleView.pauseMotion()
        statusDotPulse?.pause()
        heroDotPulse?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        statusDotPulse?.cancel()
        heroDotPulse?.cancel()
        statusDotPulse = null
        heroDotPulse = null
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_CURRENT_TAB, currentTabIndex)
        super.onSaveInstanceState(outState)
    }

    private fun bindViews() {
        // Top bar
        topBarTitle = findViewById(R.id.topBarTitle)
        statusPill = findViewById(R.id.statusPill)
        statusPillDot = findViewById(R.id.statusPillDot)
        statusPillText = findViewById(R.id.statusPillText)
        historyTopActions = findViewById(R.id.historyTopActions)
        selectAllTextButton = findViewById(R.id.selectAllTextButton)
        refreshHistoryButton = findViewById(R.id.refreshHistoryButton)
        consoleTopActions = findViewById(R.id.consoleTopActions)

        // Containers
        tabConfigContainer = findViewById(R.id.tabConfigContainer)
        tabHistoryContainer = findViewById(R.id.tabHistoryContainer)
        tabConsoleContainer = findViewById(R.id.tabConsoleContainer)
        tabStatusContainer = findViewById(R.id.tabStatusContainer)
        auroraBackgroundView = findViewById(R.id.auroraBackgroundView)
        antigravityParticleView = findViewById(R.id.antigravityParticleView)
        liquidGlassNavBar = findViewById(R.id.liquidGlassNavBar)

        // Config
        configContentColumn = findViewById(R.id.configContentColumn)
        configAlertBanner = findViewById(R.id.configAlertBanner)
        configAlertBannerText = findViewById(R.id.configAlertBannerText)
        heroStatsCard = findViewById(R.id.heroStatsCard)
        heroOnlineDot = findViewById(R.id.heroOnlineDot)
        todayForwardCount = findViewById(R.id.todayForwardCount)
        lastTriggerValue = findViewById(R.id.lastTriggerValue)
        sparklineAreaView = findViewById(R.id.sparklineAreaView)
        successRateValue = findViewById(R.id.successRateValue)
        lastForwardCard = findViewById(R.id.lastForwardCard)
        lastForwardResultValue = findViewById(R.id.lastForwardResultValue)
        themeSegmented = findViewById(R.id.themeSegmented)
        retryFailedBar = findViewById(R.id.retryFailedBar)
        retryFailedText = findViewById(R.id.retryFailedText)
        retryFailedButton = findViewById(R.id.retryFailedButton)
        forwardConfigInfoBtn = findViewById(R.id.forwardConfigInfoBtn)
        forwardModeSegmented = findViewById(R.id.forwardModeSegmented)
        webhookTemplatePanel = findViewById(R.id.webhookTemplatePanel)
        customScriptPanel = findViewById(R.id.customScriptPanel)
        scriptEngineInfoBtn = findViewById(R.id.scriptEngineInfoBtn)
        scriptStatusBadge = findViewById(R.id.scriptStatusBadge)
        scriptPreviewCard = findViewById(R.id.scriptPreviewCard)
        scriptPreviewText = findViewById(R.id.scriptPreviewText)
        barkApiInputLayout = findViewById(R.id.barkApiInputLayout)
        barkApiInput = findViewById(R.id.barkApiInput)
        forwardPrimaryActionButton = findViewById(R.id.forwardPrimaryActionButton)
        sendTestForwardButton = findViewById(R.id.sendTestForwardButton)
        openAppSettingsRow = findViewById(R.id.openAppSettingsRow)
        appSettingsInfoBtn = findViewById(R.id.appSettingsInfoBtn)
        miuiQuickRow = findViewById(R.id.miuiQuickRow)
        openMiuiQuickRow = findViewById(R.id.openMiuiQuickRow)
        miuiQuickInfoBtn = findViewById(R.id.miuiQuickInfoBtn)
        miuiQuickBadge = findViewById(R.id.miuiQuickBadge)

        // History
        historyFilterSegmented = findViewById(R.id.historyFilterSegmented)
        smsSearchInput = findViewById(R.id.smsSearchInput)
        smsSearchClearBtn = findViewById(R.id.smsSearchClearBtn)
        smsRecyclerView = findViewById(R.id.smsRecyclerView)
        emptyStateLayout = findViewById(R.id.emptyStateLayout)
        emptyStateText = findViewById(R.id.emptyStateText)
        requestSmsPermissionButton = findViewById(R.id.requestSmsPermissionButton)
        loadingProgress = findViewById(R.id.loadingProgress)
        selectedCountText = findViewById(R.id.selectedCountText)
        forwardPillContainer = findViewById(R.id.forwardPillContainer)
        ignoreSelectedButton = findViewById(R.id.ignoreSelectedButton)
        forwardSelectedButton = findViewById(R.id.forwardSelectedButton)

        // Console
        logChartTotalBadge = findViewById(R.id.logChartTotalBadge)
        hourlyBarChartView = findViewById(R.id.hourlyBarChartView)
        consoleScroll = findViewById(R.id.consoleScroll)
        consoleOutput = findViewById(R.id.consoleOutput)
        consoleInput = findViewById(R.id.consoleInput)
        appendInputButton = findViewById(R.id.appendInputButton)
        refreshButton = findViewById(R.id.refreshButton)
        copyButton = findViewById(R.id.copyButton)
        exportButton = findViewById(R.id.exportButton)
        clearLogButtonConsole = findViewById(R.id.clearLogButtonConsole)

        // About & Permissions & Updates
        aboutContentColumn = findViewById(R.id.aboutContentColumn)
        permReceiveSmsRow = findViewById(R.id.permReceiveSmsRow)
        permReceiveSmsBadge = findViewById(R.id.permReceiveSmsBadge)
        permReadSmsRow = findViewById(R.id.permReadSmsRow)
        permReadSmsBadge = findViewById(R.id.permReadSmsBadge)
        permNotificationsRow = findViewById(R.id.permNotificationsRow)
        permNotificationsClickRow = findViewById(R.id.permNotificationsClickRow)
        permNotificationsBadge = findViewById(R.id.permNotificationsBadge)
        permNotificationListenerRow = findViewById(R.id.permNotificationListenerRow)
        permNotificationListenerInfoBtn = findViewById(R.id.permNotificationListenerInfoBtn)
        permNotificationListenerBadge = findViewById(R.id.permNotificationListenerBadge)
        notificationForwardRow = findViewById(R.id.notificationForwardRow)
        notificationForwardInfoBtn = findViewById(R.id.notificationForwardInfoBtn)
        notificationForwardSwitch = findViewById(R.id.notificationForwardSwitch)
        notificationAppsRow = findViewById(R.id.notificationAppsRow)
        notificationAppsValue = findViewById(R.id.notificationAppsValue)
        batteryOptRow = findViewById(R.id.batteryOptRow)
        batteryOptInfoBtn = findViewById(R.id.batteryOptInfoBtn)
        batteryOptBadge = findViewById(R.id.batteryOptBadge)
        autoStartRow = findViewById(R.id.autoStartRow)
        autoStartInfoBtn = findViewById(R.id.autoStartInfoBtn)
        romBatteryPolicyContainer = findViewById(R.id.romBatteryPolicyContainer)
        romBatteryPolicyRow = findViewById(R.id.romBatteryPolicyRow)
        romBatteryPolicyInfoBtn = findViewById(R.id.romBatteryPolicyInfoBtn)
        miuiSmsPermissionCard = findViewById(R.id.miuiSmsPermissionCard)
        openMiuiRow = findViewById(R.id.openMiuiRow)
        miuiAboutInfoBtn = findViewById(R.id.miuiAboutInfoBtn)
        miuiNotificationSmsValue = findViewById(R.id.miuiNotificationSmsValue)
        appVersionText = findViewById(R.id.appVersionText)
        checkUpdateRow = findViewById(R.id.checkUpdateRow)
        updateCheckSpinner = findViewById(R.id.updateCheckSpinner)
        updateStatusBadge = findViewById(R.id.updateStatusBadge)
        autoCheckUpdateRow = findViewById(R.id.autoCheckUpdateRow)
        autoCheckUpdateSwitch = findViewById(R.id.autoCheckUpdateSwitch)
        hapticsRow = findViewById(R.id.hapticsRow)
        hapticsSwitch = findViewById(R.id.hapticsSwitch)
        configBackupRow = findViewById(R.id.configBackupRow)
        configBackupInfoBtn = findViewById(R.id.configBackupInfoBtn)
        githubRow = findViewById(R.id.githubRow)
    }

    private fun setupPulseAnimators() {
        statusDotPulse = MotionUtils.createPulseAnimator(statusPillDot)
        heroDotPulse = MotionUtils.createPulseAnimator(heroOnlineDot)
    }

    private fun startPulseIfEnabled() {
        if (!MotionUtils.isAnimationEnabled()) return
        if (statusDotPulse?.isPaused == true) {
            statusDotPulse?.resume()
        } else if (statusDotPulse?.isRunning != true) {
            statusDotPulse?.start()
        }
        if (heroDotPulse?.isPaused == true) {
            heroDotPulse?.resume()
        } else if (heroDotPulse?.isRunning != true) {
            heroDotPulse?.start()
        }
    }

    private fun setupConfigTab() {
        barkApiInput.setText(AgentStateStore.getRemoteApiTemplate(this))
        barkApiInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (barkApiInputLayout.error != null) {
                    barkApiInputLayout.error = null
                }
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        forwardModeSegmented.setItems(
            labels = listOf(
                getString(R.string.mode_webhook_template),
                getString(R.string.mode_custom_script),
            ),
            selectedIndex = if (AgentStateStore.isCustomScriptEnabled(this)) 1 else 0,
        )
        forwardModeSegmented.onItemSelected = { index ->
            setForwardMode(useScript = index == 1)
        }
        forwardPrimaryActionButton.setOnClickListener {
            if (AgentStateStore.isCustomScriptEnabled(this)) {
                Haptics.tick(this)
                openScriptEditor()
            } else {
                saveBarkApiUrl()
            }
        }
        sendTestForwardButton.setOnClickListener { sendTestForward() }
        scriptPreviewCard.setOnClickListener {
            Haptics.tick(this)
            openScriptEditor()
        }
        retryFailedButton.setOnClickListener { retryFailedMessagesNow() }
        openAppSettingsRow.setOnClickListener { Haptics.tick(this); openAppSettings() }

        AuroraDialogs.bindInfoButton(forwardConfigInfoBtn, "转发配置说明") {
            "• Webhook 模板：填入接收地址并保存，点击下方变量（{title} / {sender} / {body} / {time} / {sim}）可插入到光标位置。\n" +
                "• 自定义脚本：使用 JavaScript 解析、过滤短信或应用通知并自定义请求。\n" +
                "• 两种模式以当前切换的标签为准；切换到自定义脚本后，脚本内仍可调用 webhook.send() 复用已保存的 Webhook 模板地址。"
        }
        AuroraDialogs.bindInfoButton(scriptEngineInfoBtn, "JavaScript 脚本引擎") {
            "• 当前以自定义脚本为准，优先级高于 Webhook 模板。\n" +
                "• 可在脚本内自由提取内容、忽略消息、调用 http.post() / http.get()，或通过 webhook.send() 复用模板页保存的地址。\n" +
                "• 同时支持短信（含双卡卡槽 sms.simLabel）与「关于 → 应用通知转发」中勾选的应用通知。"
        }
        AuroraDialogs.bindInfoButton(appSettingsInfoBtn, "系统权限与后台管理") {
            "跳转至系统应用详情页，可用于手动管理短信权限、通知权限、自启动以及后台省电策略，降低被系统回收的概率。"
        }
        val miuiInfoMessage =
            "小米 / MIUI / HyperOS 设备默认会拦截验证码、服务提醒等通知类短信，需开启「通知类短信」权限后才能完整接收并自动转发。"
        AuroraDialogs.bindInfoButton(miuiQuickInfoBtn, "通知类短信（MIUI）") { miuiInfoMessage }

        statusPill.setOnClickListener {
            Haptics.tick(this)
            when {
                !hasReceiveSmsPermission() || !hasReadSmsPermission() || !hasPostNotificationsPermission() ->
                    requestRequiredPermissionsIfNeeded()
                !AgentStateStore.isForwardingConfigured(this) -> {
                    if (AgentStateStore.isCustomScriptEnabled(this)) {
                        openScriptEditor()
                    } else {
                        barkApiInput.requestFocus()
                    }
                }
                else ->
                    Toast.makeText(this, "短信监听服务运行中", Toast.LENGTH_SHORT).show()
            }
        }
        MotionUtils.attachPressSpring(statusPill, pressedScale = 0.95f)
        MotionUtils.attachPressSpring(forwardPrimaryActionButton)
        MotionUtils.attachPressSpring(sendTestForwardButton)
        MotionUtils.attachPressSpring(scriptPreviewCard, pressedScale = 0.985f)
        MotionUtils.attachPressSpring(retryFailedButton)
        MotionUtils.attachPressSpring(openAppSettingsRow, pressedScale = 0.988f)
        MotionUtils.attachPressSpring(configAlertBanner, pressedScale = 0.98f)

        val placeholderBindings = listOf(
            R.id.chipTitle to "{title}",
            R.id.chipSender to "{sender}",
            R.id.chipBody to "{body}",
            R.id.chipTime to "{time}",
            R.id.chipSim to "{sim}",
        )
        placeholderBindings.forEach { (viewId, token) ->
            val chip = findViewById<TextView>(viewId)
            chip.setOnClickListener { Haptics.tick(this); insertPlaceholder(token) }
            MotionUtils.attachPressSpring(chip, pressedScale = 0.94f)
        }

        if (MiuiPermissionHelper.isMiuiDevice()) {
            miuiQuickRow.visibility = View.VISIBLE
            openMiuiQuickRow.setOnClickListener { Haptics.tick(this); openMiuiNotificationSmsSettings() }
            // 整行都能点：只绑内层行时，点分隔线附近那块区域没反应。
            miuiQuickRow.setOnClickListener { Haptics.tick(this); openMiuiNotificationSmsSettings() }
            MotionUtils.attachPressSpring(openMiuiQuickRow, pressedScale = 0.988f)
        }

        configAlertBanner.setOnClickListener {
            Haptics.tick(this)
            when {
                !hasReceiveSmsPermission() || !hasReadSmsPermission() || !hasPostNotificationsPermission() ->
                    requestRequiredPermissionsIfNeeded()
                AgentStateStore.isCustomScriptEnabled(this) ->
                    openScriptEditor()
                else ->
                    barkApiInput.requestFocus()
            }
        }

        // 最近状态：默认只显示成功 / 失败 / 已忽略；点一下或长按都弹出具体原因，
        // 卡片本身不再展开变高。
        lastForwardCard.setOnClickListener {
            Haptics.tick(this)
            showLastForwardDetailDialog()
        }
        lastForwardCard.setOnLongClickListener {
            Haptics.confirm(this)
            showLastForwardDetailDialog()
            true
        }
        MotionUtils.attachPressSpring(lastForwardCard)
    }

    private fun setForwardMode(useScript: Boolean) {
        if (AgentStateStore.isCustomScriptEnabled(this) == useScript) return
        AgentStateStore.setCustomScriptEnabled(this, useScript)
        EventLogStore.append(
            this,
            "配置",
            LogCodes.CFG_MODE_CHANGED,
            if (useScript) "已切换为自定义脚本转发模式" else "已切换为 Webhook 模板转发模式",
        )
        renderConfigState()
        val activePanel = if (useScript) customScriptPanel else webhookTemplatePanel
        activePanel.animate().cancel()
        activePanel.alpha = 0f
        activePanel.animate().alpha(1f).setDuration(140L).start()
    }

    private fun refreshForwardModeUi() {
        val useScript = AgentStateStore.isCustomScriptEnabled(this)
        webhookTemplatePanel.visibility = if (useScript) View.GONE else View.VISIBLE
        customScriptPanel.visibility = if (useScript) View.VISIBLE else View.GONE
        forwardModeSegmented.setSelectedIndex(if (useScript) 1 else 0, notify = false)
        forwardPrimaryActionButton.setText(
            if (useScript) R.string.action_edit_script else R.string.save_remote_api,
        )

        val script = AgentStateStore.getCustomScript(this).trim()
        if (script.isEmpty()) {
            AuroraBadges.apply(scriptStatusBadge, "未编写", AuroraBadges.Tone.WARN)
            scriptPreviewText.text = getString(R.string.script_empty_preview)
            scriptPreviewText.setTextColor(getColor(R.color.aurora_text_tertiary))
        } else {
            val lineCount = script.count { it == '\n' } + 1
            AuroraBadges.apply(scriptStatusBadge, "已就绪 · $lineCount 行", AuroraBadges.Tone.SUCCESS)
            scriptPreviewText.text = script.lineSequence()
                .filter { it.isNotBlank() }
                .take(2)
                .joinToString("\n")
                .ifBlank { script }
            scriptPreviewText.setTextColor(getColor(R.color.aurora_text_secondary))
        }
    }

    private fun openScriptEditor() {
        startActivity(Intent(this, ScriptEditorActivity::class.java))
    }

    private fun applyThemeMode(mode: Int) {
        if (ThemePreferences.getThemeMode(this) == mode) return
        ThemePreferences.setThemeMode(this, mode)
        ThemePreferences.applySavedMode(this)
        recreate()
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

    /**
     * 最近转发结果：卡片上只显示成功 / 失败 / 已忽略；具体原因（存储的
     * "成功/失败/已忽略：原因，耗时 Xms" 去掉前缀即原因）在弹框里看。
     */
    private fun renderLastForwardResult() {
        val stored = AgentStateStore.getLastForwardResult(this)
        if (stored.isBlank()) {
            lastForwardResultValue.text = getString(R.string.last_forward_empty)
            lastForwardResultValue.setTextColor(getColor(R.color.aurora_text_secondary))
            lastForwardRendered = ""
            return
        }
        if (stored != lastForwardRendered) {
            if (forwardHapticsArmed) {
                when {
                    stored.startsWith("成功") -> Haptics.success(this)
                    stored.startsWith("失败") -> Haptics.error(this)
                    stored.startsWith("已忽略") -> Haptics.tick(this)
                }
            }
            lastForwardRendered = stored
        }
        val successful = stored.startsWith("成功")
        val failed = stored.startsWith("失败")
        val skipped = stored.startsWith("已忽略")
        lastForwardResultValue.text = when {
            successful -> getString(R.string.last_forward_success)
            failed -> getString(R.string.last_forward_failed)
            skipped -> getString(R.string.last_forward_skipped)
            else -> stored
        }
        lastForwardResultValue.setTextColor(
            getColor(
                when {
                    successful -> R.color.aurora_emerald
                    failed -> R.color.aurora_rose
                    skipped -> R.color.aurora_amber
                    else -> R.color.aurora_text_primary
                },
            ),
        )
    }

    /** 最近状态详情弹框：标题是成功 / 失败 / 已忽略，副标题展示日志代码（如有），正文是原因与耗时，可选中复制。 */
    private fun showLastForwardDetailDialog() {
        val stored = lastForwardRendered
        if (stored.isBlank()) return
        val titleRes = when {
            stored.startsWith("成功") -> R.string.last_forward_success
            stored.startsWith("已忽略") -> R.string.last_forward_skipped
            else -> R.string.last_forward_failed
        }
        val codeMatch = Regex("""\[([A-Z]\d{3})\]""").find(stored)
        val subtitle = codeMatch?.groupValues?.get(1)?.let { "日志代码：$it" }
        val detail = stored
            .replace(Regex("""^(?:成功|失败|已忽略)(?:\s*\[[A-Z]\d{3}\])?："""), "")
            .trim()
        SelectableTextDialog.show(
            this,
            title = getString(titleRes),
            subtitle = subtitle,
            body = detail.ifBlank { stored },
        )
    }

    private fun setupHistoryTab() {
        smsRecyclerView.layoutManager = LinearLayoutManager(this)
        historyAdapter = SmsHistoryAdapter(emptyList()) { selectedCount ->
            updateForwardButtonState(selectedCount)
        }
        smsRecyclerView.adapter = historyAdapter
        smsRecyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || isLoadingSms || !hasMoreInboxSms) return
                val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return
                val total = lm.itemCount
                val lastVisible = lm.findLastVisibleItemPosition()
                if (total > 0 && lastVisible >= total - 15) {
                    smsLoadLimit += SMS_PAGE_SIZE
                    loadSmsFromInbox(limit = smsLoadLimit, silent = true)
                }
            }
        })

        historyFilterSegmented.setItems(
            labels = listOf("全部", "未转发", "已转发"),
            selectedIndex = currentFilter,
        )
        historyFilterSegmented.onItemSelected = { index ->
            setHistoryFilter(index)
        }

        smsSearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentSearchQuery = s?.toString()?.trim().orEmpty()
                smsSearchClearBtn.visibility = if (currentSearchQuery.isNotEmpty()) View.VISIBLE else View.GONE
                if (currentSearchQuery.isNotEmpty() && hasMoreInboxSms && !isLoadingSms && hasReadSmsPermission()) {
                    smsLoadLimit = Int.MAX_VALUE
                    loadSmsFromInbox(limit = smsLoadLimit, silent = true)
                }
                applyHistoryFilter()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        smsSearchClearBtn.setOnClickListener {
            Haptics.tick(this)
            smsSearchInput.text?.clear()
        }

        selectAllTextButton.setOnClickListener {
            if (visibleSmsItems.isEmpty()) return@setOnClickListener
            Haptics.tick(this)
            historyAdapter.selectAll(!isAllSelected)
        }
        refreshHistoryButton.setOnClickListener { Haptics.tick(this); checkPermissionAndLoadSms() }
        requestSmsPermissionButton.setOnClickListener {
            Haptics.tick(this)
            requestPermissions(arrayOf(Manifest.permission.READ_SMS), REQUEST_READ_SMS_PERMISSION_TAB)
        }
        ignoreSelectedButton.setOnClickListener { toggleIgnoreSelectedSms() }
        forwardSelectedButton.setOnClickListener { Haptics.tick(this); forwardSelectedSms() }
        MotionUtils.attachPressSpring(selectAllTextButton, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(refreshHistoryButton, pressedScale = 0.92f)
        MotionUtils.attachPressSpring(smsSearchClearBtn, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(requestSmsPermissionButton, pressedScale = 0.96f)
        MotionUtils.attachPressSpring(ignoreSelectedButton, pressedScale = 0.975f)
        MotionUtils.attachPressSpring(forwardSelectedButton, pressedScale = 0.975f)

    }

    private var lastKeyboardVisible = false

    /**
     * 键盘弹起时转发悬浮按钮和日志页输入框都贴着键盘、底栏暂时收起来；
     * 键盘收起后都恢复。之前靠 WindowInsets 监听，insets 在中途被消费就
     * 不触发，按钮和键盘之间还是空一大块。改成量根布局的可见高度：键盘顶起
     * 窗口时可见高度会缩掉一大截（>15% 屏幕高），这个在所有机型上都可靠。
     * 只在键盘开/合变化时动一次，不会每帧都改。
     */
    private fun setupKeyboardHandling() {
        val root = findViewById<View>(android.R.id.content)
        root.viewTreeObserver.addOnGlobalLayoutListener {
            val rect = Rect()
            root.getWindowVisibleDisplayFrame(rect)
            val screenHeight = root.rootView.height
            val keypadHeight = screenHeight - rect.bottom
            val keyboardVisible = keypadHeight > screenHeight * 0.15
            if (keyboardVisible == lastKeyboardVisible) return@addOnGlobalLayoutListener
            lastKeyboardVisible = keyboardVisible
            val density = resources.displayMetrics.density
            val paddingBottom = ((if (keyboardVisible) 12 else 92) * density).toInt()
            forwardPillContainer.setPadding(
                forwardPillContainer.paddingLeft,
                forwardPillContainer.paddingTop,
                forwardPillContainer.paddingRight,
                paddingBottom,
            )
            // 日志页的输入框平时底部留 96dp 给底栏；键盘出来后只留 12dp，
            // 否则输入框和键盘之间也会空出一大块（和短信页按钮一个毛病）。
            val consolePaddingBottom =
                ((if (keyboardVisible) 12 else 96) * density).toInt()
            tabConsoleContainer.setPadding(
                tabConsoleContainer.paddingLeft,
                tabConsoleContainer.paddingTop,
                tabConsoleContainer.paddingRight,
                consolePaddingBottom,
            )
            // 键盘出来时底栏会挡在按钮和键盘中间，暂时收起来；收起键盘就回来。
            liquidGlassNavBar.visibility = if (keyboardVisible) View.GONE else View.VISIBLE
            updateConfigBottomPadding()
            if (!keyboardVisible) {
                liquidGlassNavBar.post {
                    updateConfigBottomPadding()
                    (tabConfigContainer as? ScrollView)?.scrollTo(0, 0)
                }
            }
        }
    }

    private fun setupConsoleTab() {
        appendInputButton.setOnClickListener { appendManualInput() }
        consoleInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                appendManualInput()
                true
            } else {
                false
            }
        }
        refreshButton.setOnClickListener {
            Haptics.tick(this)
            renderConsole()
            loadForwardAnalytics(animateCharts = true)
        }
        copyButton.setOnClickListener { Haptics.tick(this); copyConsole() }
        exportButton.setOnClickListener { Haptics.tick(this); exportConsole() }
        clearLogButtonConsole.setOnClickListener { Haptics.tick(this); clearConsole() }
        MotionUtils.attachPressSpring(refreshButton, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(copyButton, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(exportButton, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(clearLogButtonConsole, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(appendInputButton, pressedScale = 0.95f)
    }

    private fun setupAboutTab() {
        val currentVersion = UpdateChecker.getCurrentVersionName(this)
        appVersionText.text = "v$currentVersion"

        permReceiveSmsRow.setOnClickListener {
            Haptics.tick(this)
            if (!hasReceiveSmsPermission()) {
                requestPermissions(arrayOf(Manifest.permission.RECEIVE_SMS), RUNTIME_PERMISSIONS_REQUEST_CODE)
            } else {
                openAppSettings()
            }
        }
        permReadSmsRow.setOnClickListener {
            Haptics.tick(this)
            if (!hasReadSmsPermission()) {
                requestPermissions(arrayOf(Manifest.permission.READ_SMS), RUNTIME_PERMISSIONS_REQUEST_CODE)
            } else {
                openAppSettings()
            }
        }
        MotionUtils.attachPressSpring(permReceiveSmsRow, pressedScale = 0.988f)
        MotionUtils.attachPressSpring(permReadSmsRow, pressedScale = 0.988f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permNotificationsRow.visibility = View.VISIBLE
            permNotificationsClickRow.setOnClickListener {
                Haptics.tick(this)
                if (!hasPostNotificationsPermission()) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), RUNTIME_PERMISSIONS_REQUEST_CODE)
                } else {
                    openAppSettings()
                }
            }
            MotionUtils.attachPressSpring(permNotificationsClickRow, pressedScale = 0.988f)
        }
        if (MiuiPermissionHelper.isMiuiDevice()) {
            miuiSmsPermissionCard.visibility = View.VISIBLE
            openMiuiRow.setOnClickListener { Haptics.tick(this); openMiuiNotificationSmsSettings() }
            // 整张卡都能点：只绑内层行时，点卡片上半部分（标题区）没反应。
            miuiSmsPermissionCard.setOnClickListener { Haptics.tick(this); openMiuiNotificationSmsSettings() }
            MotionUtils.attachPressSpring(openMiuiRow, pressedScale = 0.988f)
        }

        autoCheckUpdateSwitch.isChecked = UpdatePreferences.isAutoCheckEnabled(this)
        autoCheckUpdateSwitch.setOnCheckedChangeListener { _, isChecked ->
            Haptics.tick(this)
            UpdatePreferences.setAutoCheckEnabled(this, isChecked)
        }
        autoCheckUpdateRow.setOnClickListener { autoCheckUpdateSwitch.toggle() }

        hapticsSwitch.isChecked = Haptics.isEnabled(this)
        hapticsSwitch.setOnCheckedChangeListener { _, isChecked ->
            Haptics.setEnabled(this, isChecked)
            if (isChecked) Haptics.tick(this)
        }
        hapticsRow.setOnClickListener { hapticsSwitch.toggle() }

        // 外观：主题切换（跟随系统 / 浅色 / 深色），切完重建页面生效。
        themeSegmented.setItems(
            labels = listOf(
                getString(R.string.theme_system),
                getString(R.string.theme_light),
                getString(R.string.theme_dark),
            ),
            selectedIndex = themeModeToIndex(ThemePreferences.getThemeMode(this)),
        )
        themeSegmented.onItemSelected = { index ->
            applyThemeMode(indexToThemeMode(index))
        }

        checkUpdateRow.setOnClickListener {
            Haptics.tick(this)
            val cached = latestAvailableUpdate
            val active = UpdateInstaller.currentActiveState()
            when {
                cached != null && !isCheckingUpdate ->
                    showUpdateDialog(cached, isManual = true)
                active is UpdateInstaller.DownloadState.Completed && active.apkFile.exists() ->
                    UpdateInstaller.openInstaller(this, active.apkFile)
                else ->
                    performUpdateCheck(isManual = true)
            }
        }
        MotionUtils.attachPressSpring(checkUpdateRow, pressedScale = 0.988f)

        batteryOptRow.setOnClickListener {
            Haptics.tick(this)
            BatteryOptimizationHelper.requestIgnoreBatteryOptimizations(this)
        }
        autoStartRow.setOnClickListener {
            Haptics.tick(this)
            BatteryOptimizationHelper.openRomAutoStartSettings(this)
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
                Haptics.tick(this)
                BatteryOptimizationHelper.openRomBatteryPolicySettings(this)
            }
            AuroraDialogs.bindInfoButton(romBatteryPolicyInfoBtn, "后台省电策略") {
                "独立于原生 Doze 电池白名单，部分国产系统（如小米 / OPPO / vivo / 华为 / 荣耀 / 三星）还会单独限制后台耗电。建议在此将本应用设为「无限制」，避免息屏后被系统清理。"
            }
            MotionUtils.attachPressSpring(romBatteryPolicyRow, pressedScale = 0.988f)
        }

        permNotificationListenerRow.setOnClickListener {
            Haptics.tick(this)
            AppNotificationListenerService.openNotificationAccessSettings(this)
        }
        AuroraDialogs.bindInfoButton(permNotificationListenerInfoBtn, "应用通知使用权") {
            "开启后，本应用可读取你在下方勾选的第三方应用通知，并交给自定义脚本或 Webhook 模板转发。未勾选的应用通知不会被读取或记录。"
        }
        MotionUtils.attachPressSpring(permNotificationListenerRow, pressedScale = 0.988f)

        notificationForwardSwitch.isChecked = AgentStateStore.isNotificationForwardEnabled(this)
        notificationForwardSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressNotifSwitchCallback) return@setOnCheckedChangeListener
            Haptics.tick(this)
            if (isChecked && !AppNotificationListenerService.isNotificationAccessGranted(this)) {
                suppressNotifSwitchCallback = true
                notificationForwardSwitch.isChecked = false
                suppressNotifSwitchCallback = false
                val dialog = AuroraDialogs.builder(this)
                    .setTitle("需要「应用通知使用权」")
                    .setMessage("开启转发应用通知前，请先在系统设置中授予 SMS-SENDER 通知使用权限。")
                    .setPositiveButton("去开启") { _, _ ->
                        Haptics.tick(this)
                        AppNotificationListenerService.openNotificationAccessSettings(this)
                    }
                    .setNegativeButton("暂不") { _, _ ->
                        Haptics.tick(this)
                    }
                    .show()
                AuroraDialogs.style(dialog, this)
                return@setOnCheckedChangeListener
            }
            AgentStateStore.setNotificationForwardEnabled(this, isChecked)
            if (isChecked && AgentStateStore.getNotificationAllowedPackages(this).isEmpty()) {
                Toast.makeText(this, "请继续在「监听应用范围」中勾选要转发的应用", Toast.LENGTH_SHORT).show()
            }
        }
        notificationForwardRow.setOnClickListener { notificationForwardSwitch.toggle() }
        AuroraDialogs.bindInfoButton(notificationForwardInfoBtn, "转发应用通知") {
            "开启后，仅转发「监听应用范围」内已勾选应用的通知（自动跳过常驻通知与前台服务通知）。在自定义脚本中可通过 sms.type === \"notification\" 或编写 onNotification(msg, ctx) 单独处理。"
        }
        notificationAppsRow.setOnClickListener {
            Haptics.tick(this)
            AppNotificationPickerDialog.show(this) { count ->
                renderAboutState()
                Toast.makeText(this, "已更新监听应用（共 $count 个）", Toast.LENGTH_SHORT).show()
            }
        }
        MotionUtils.attachPressSpring(notificationAppsRow, pressedScale = 0.988f)

        configBackupRow.setOnClickListener {
            Haptics.tick(this)
            showConfigBackupDialog()
        }
        AuroraDialogs.bindInfoButton(configBackupInfoBtn, "配置备份与导入") {
            "将 Webhook 模板、自定义脚本、转发模式、通知转发开关与已选应用范围、主题/触感等设置导出为 JSON 文件，卸载重装或换机时可一键恢复。"
        }
        MotionUtils.attachPressSpring(configBackupRow, pressedScale = 0.988f)

        githubRow.setOnClickListener { Haptics.tick(this); openUrl(UpdateChecker.REPO_URL) }
        MotionUtils.attachPressSpring(githubRow, pressedScale = 0.988f)
    }

    private fun setupNavigation() {
        val baseBottomMargin = (16f * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(liquidGlassNavBar) { view, insets ->
            val navInset = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            val lp = view.layoutParams as? ViewGroup.MarginLayoutParams
            if (lp != null) {
                lp.bottomMargin = baseBottomMargin + navInset
                view.layoutParams = lp
            }
            liquidGlassNavBar.post { updateConfigBottomPadding() }
            insets
        }
        val layoutSyncListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateConfigBottomPadding()
        }
        liquidGlassNavBar.addOnLayoutChangeListener(layoutSyncListener)
        tabConfigContainer.addOnLayoutChangeListener(layoutSyncListener)

        liquidGlassNavBar.backdropSource = findViewById(R.id.liquidGlassBackdrop)
        val isNightMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        liquidGlassNavBar.applyAppleStyle(isNightMode)
        liquidGlassNavBar.setTabs(
            listOf(
                LiquidGlassTabBar.TabItem(
                    getString(R.string.nav_config),
                    ContextCompat.getDrawable(this, R.drawable.ic_link_24),
                ),
                LiquidGlassTabBar.TabItem(
                    getString(R.string.nav_history),
                    ContextCompat.getDrawable(this, R.drawable.ic_history_24),
                ),
                LiquidGlassTabBar.TabItem(
                    getString(R.string.nav_console),
                    ContextCompat.getDrawable(this, R.drawable.ic_terminal_24),
                ),
                LiquidGlassTabBar.TabItem(
                    getString(R.string.nav_about),
                    ContextCompat.getDrawable(this, R.drawable.ic_settings_24),
                ),
            ),
        )
        liquidGlassNavBar.onTabSelected = { index ->
            if (!suppressTabSelectedCallback) {
                Haptics.tick(this)
                switchTab(index, animate = true)
            }
        }
    }

    private fun updateConfigBottomPadding() {
        val density = resources.displayMetrics.density
        val breathingGap = (12f * density).toInt()
        val target = when {
            lastKeyboardVisible -> breathingGap
            liquidGlassNavBar.visibility == View.VISIBLE &&
                tabConfigContainer.visibility == View.VISIBLE &&
                liquidGlassNavBar.height > 0 &&
                tabConfigContainer.height > 0 -> {
                tabConfigContainer.getLocationInWindow(tabLoc)
                liquidGlassNavBar.getLocationInWindow(navLoc)
                val tabBottom = tabLoc[1] + tabConfigContainer.height
                val unscaledNavTop = navLoc[1] +
                    ((liquidGlassNavBar.scaleY - 1f) * liquidGlassNavBar.height / 2f).toInt() -
                    liquidGlassNavBar.translationY.toInt()
                val overlap = (tabBottom - unscaledNavTop).coerceAtLeast(0)
                overlap + breathingGap
            }
            else -> return
        }
        if (tabConfigContainer.paddingBottom != target) {
            if (tabConfigContainer.isInLayout) {
                tabConfigContainer.post {
                    if (tabConfigContainer.paddingBottom != target) {
                        tabConfigContainer.setPadding(
                            tabConfigContainer.paddingLeft,
                            tabConfigContainer.paddingTop,
                            tabConfigContainer.paddingRight,
                            target,
                        )
                    }
                }
            } else {
                tabConfigContainer.setPadding(
                    tabConfigContainer.paddingLeft,
                    tabConfigContainer.paddingTop,
                    tabConfigContainer.paddingRight,
                    target,
                )
            }
        }
    }

    private fun containerForTab(index: Int): View = when (index) {
        TAB_CONFIG -> tabConfigContainer
        TAB_HISTORY -> tabHistoryContainer
        TAB_CONSOLE -> tabConsoleContainer
        else -> tabStatusContainer
    }

    private fun switchTab(index: Int, animate: Boolean) {
        val outgoing = containerForTab(currentTabIndex)
        val incoming = containerForTab(index)
        val slideRight = index > currentTabIndex
        currentTabIndex = index
        // 程序切页（重建后恢复选中页）也要同步 tabBar 的选中态，否则 setTabs 重置为
        // 第 0 个后，页在“关于”、底栏却亮着“配置”。库的 selectedIndex 会触发回调，
        // 用标记压住，避免递归切页；已是目标页时不重复设。
        if (liquidGlassNavBar.selectedIndex != index) {
            suppressTabSelectedCallback = true
            liquidGlassNavBar.selectedIndex = index
            suppressTabSelectedCallback = false
        }
        auroraBackgroundView.setTabFocus(index, 4, animate = animate)

        if (animate) {
            MotionUtils.transitionTab(outgoing, incoming, slideRight)
        } else {
            tabConfigContainer.visibility = if (index == TAB_CONFIG) View.VISIBLE else View.GONE
            tabHistoryContainer.visibility = if (index == TAB_HISTORY) View.VISIBLE else View.GONE
            tabConsoleContainer.visibility = if (index == TAB_CONSOLE) View.VISIBLE else View.GONE
            tabStatusContainer.visibility = if (index == TAB_ABOUT) View.VISIBLE else View.GONE
        }

        statusPill.visibility = if (index == TAB_CONFIG) View.VISIBLE else View.GONE
        historyTopActions.visibility = if (index == TAB_HISTORY) View.VISIBLE else View.GONE
        consoleTopActions.visibility = if (index == TAB_CONSOLE) View.VISIBLE else View.GONE

        topBarTitle.text = when (index) {
            TAB_CONFIG -> "SMS-SENDER"
            TAB_HISTORY -> "短信"
            TAB_CONSOLE -> "日志"
            else -> "关于"
        }

        when (index) {
            TAB_CONFIG -> {
                renderConfigState()
                tabConfigContainer.post { updateConfigBottomPadding() }
                if (animate) {
                    MotionUtils.staggerReveal(configContentColumn, 32L)
                    sparklineAreaView.animateIn()
                }
            }
            TAB_HISTORY -> checkPermissionAndLoadSms(forceReload = !hasLoadedSmsHistory)
            TAB_CONSOLE -> {
                renderConsole()
                if (animate) {
                    hourlyBarChartView.animateIn()
                }
            }
            TAB_ABOUT -> {
                renderAboutState()
                if (animate) {
                    MotionUtils.staggerReveal(aboutContentColumn, 32L)
                }
            }
        }
    }

    private fun refreshCurrentTab(animate: Boolean = false) {
        when (currentTabIndex) {
            TAB_CONFIG -> renderConfigState()
            TAB_HISTORY -> checkPermissionAndLoadSms(forceReload = !hasLoadedSmsHistory)
            TAB_CONSOLE -> {
                renderConsole()
                if (animate) hourlyBarChartView.animateIn()
            }
            TAB_ABOUT -> renderAboutState()
        }
    }

    private fun loadForwardAnalytics(animateCharts: Boolean) {
        thread(name = "sms-analytics-loader") {
            val now = System.currentTimeMillis()
            val since24h = now - 24L * 60L * 60L * 1000L
            val startOfToday = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

            val buckets = IntArray(12)
            var todayCount = 0
            var sentCount = 0
            var failedCount = 0
            var pendingOrFailedTotal = 0

            runCatching {
                val dao = SmsAgentDatabase.get(this).smsMessageDao()
                val recent = dao.getRecentMessages(since24h)
                pendingOrFailedTotal = dao.getByStatuses(
                    statuses = listOf(SmsForwardStatus.PENDING, SmsForwardStatus.FAILED),
                    limit = 99,
                ).size
                recent.forEach { msg ->
                    if (msg.receivedAtMillis >= startOfToday && msg.status == SmsForwardStatus.SENT) {
                        todayCount++
                    }
                    when (msg.status) {
                        SmsForwardStatus.SENT -> sentCount++
                        SmsForwardStatus.FAILED -> failedCount++
                    }
                    if (msg.status != SmsForwardStatus.SKIPPED) {
                        val ageHours = ((now - msg.receivedAtMillis) / (60L * 60L * 1000L)).toInt()
                        val bucketFromEnd = (ageHours / 2).coerceIn(0, 11)
                        val idx = 11 - bucketFromEnd
                        buckets[idx]++
                    }
                }
            }

            val total24h = buckets.sum()
            val settled = sentCount + failedCount
            val rateText = if (settled > 0) {
                String.format(Locale.US, "%.0f%%", (sentCount.toFloat() / settled.toFloat()) * 100f)
            } else {
                "--"
            }

            val slotList = buckets.toList()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                todayForwardCount.text = todayCount.toString()
                successRateValue.text = rateText
                logChartTotalBadge.text = "$total24h 条"
                // 趋势图一直显示：没数据时只画淡淡的坐标轴，占着自适应布局撑出来的高度。
                sparklineAreaView.visibility = View.VISIBLE
                sparklineAreaView.setData(slotList, animate = animateCharts)
                hourlyBarChartView.setData(slotList, animate = animateCharts)
                if (pendingOrFailedTotal > 0) {
                    retryFailedBar.visibility = View.VISIBLE
                    retryFailedText.text = "有 $pendingOrFailedTotal 条待发/失败记录"
                } else {
                    retryFailedBar.visibility = View.GONE
                }
            }
        }
    }

    private fun refreshStatusIndicators() {
        val hasSmsPerms = hasReceiveSmsPermission() && hasReadSmsPermission()
        val hasForwardConfig = AgentStateStore.isForwardingConfigured(this)

        when {
            !hasSmsPerms -> {
                statusPill.setBackgroundResource(R.drawable.pill_rose)
                statusPillDot.setBackgroundResource(R.drawable.status_dot_warn)
                heroOnlineDot.setBackgroundResource(R.drawable.status_dot_warn)
                statusPillText.text = getString(R.string.status_missing_perm)
                statusPillText.setTextColor(getColor(R.color.aurora_rose))
            }
            !hasForwardConfig -> {
                statusPill.setBackgroundResource(R.drawable.status_pill_warn)
                statusPillDot.setBackgroundResource(R.drawable.status_dot_warn)
                heroOnlineDot.setBackgroundResource(R.drawable.status_dot_warn)
                statusPillText.text = getString(R.string.status_unconfigured)
                statusPillText.setTextColor(getColor(R.color.aurora_amber))
            }
            else -> {
                statusPill.setBackgroundResource(R.drawable.pill_emerald)
                statusPillDot.setBackgroundResource(R.drawable.status_dot_ok)
                heroOnlineDot.setBackgroundResource(R.drawable.status_dot_ok)
                statusPillText.text = getString(R.string.status_running)
                statusPillText.setTextColor(getColor(R.color.aurora_emerald))
            }
        }
    }

    private fun renderConfigState() {
        refreshForwardModeUi()
        refreshStatusIndicators()

        val hasSmsPerms = hasReceiveSmsPermission() && hasReadSmsPermission()
        val useScript = AgentStateStore.isCustomScriptEnabled(this)
        val hasForwardConfig = AgentStateStore.isForwardingConfigured(this)

        when {
            !hasSmsPerms -> {
                configAlertBanner.visibility = View.VISIBLE
                configAlertBannerText.text = getString(R.string.banner_missing_perm)
            }
            !hasForwardConfig -> {
                configAlertBanner.visibility = View.VISIBLE
                configAlertBannerText.text = getString(
                    if (useScript) R.string.banner_missing_script else R.string.banner_missing_api,
                )
            }
            !hasPostNotificationsPermission() -> {
                configAlertBanner.visibility = View.VISIBLE
                configAlertBannerText.text = "未开启通知权限，后台保活提醒可能被系统隐藏，点此授权"
            }
            else -> {
                configAlertBanner.visibility = View.GONE
            }
        }

        val lastTriggerTime = AgentStateStore.getLastTriggerTime(this)
        lastTriggerValue.text = if (lastTriggerTime == 0L) {
            getString(R.string.last_trigger_empty)
        } else {
            TimeFormatter.format(lastTriggerTime)
        }

        renderLastForwardResult()

        if (MiuiPermissionHelper.isMiuiDevice()) {
            applyMiuiBadge(miuiQuickBadge, MiuiPermissionHelper.hasNotificationSmsPermission(this))
        }
    }

    private fun renderAboutState() {
        applyPermissionBadge(permReceiveSmsBadge, hasReceiveSmsPermission())
        applyPermissionBadge(permReadSmsBadge, hasReadSmsPermission())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            applyPermissionBadge(permNotificationsBadge, hasPostNotificationsPermission())
        }
        val notifAccess = AppNotificationListenerService.isNotificationAccessGranted(this)
        if (notifAccess) {
            AuroraBadges.apply(
                permNotificationListenerBadge,
                getString(R.string.permission_granted),
                AuroraBadges.Tone.SUCCESS,
            )
        } else {
            AuroraBadges.apply(
                permNotificationListenerBadge,
                getString(R.string.permission_denied),
                AuroraBadges.Tone.WARN,
            )
        }
        suppressNotifSwitchCallback = true
        notificationForwardSwitch.isChecked =
            notifAccess && AgentStateStore.isNotificationForwardEnabled(this)
        suppressNotifSwitchCallback = false
        val allowedCount = AgentStateStore.getNotificationAllowedPackages(this).size
        notificationAppsValue.text = if (allowedCount == 0) "未选择" else "已选 $allowedCount 个"
        val ignoringBattery = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(this)
        if (ignoringBattery) {
            AuroraBadges.apply(batteryOptBadge, "已加白", AuroraBadges.Tone.SUCCESS)
        } else {
            AuroraBadges.apply(batteryOptBadge, "未加白", AuroraBadges.Tone.WARN)
        }
        if (MiuiPermissionHelper.isMiuiDevice()) {
            val granted = MiuiPermissionHelper.hasNotificationSmsPermission(this)
            applyMiuiBadge(miuiNotificationSmsValue, granted)
            // 这一行不要禁用：权限已开时禁用会让点击完全没反应，
            // 连“已开启”的提示都出不来；点的反馈在 openMiuiNotificationSmsSettings 里。
        }
    }

    private fun applyPermissionBadge(badge: TextView, granted: Boolean) {
        if (granted) {
            AuroraBadges.apply(badge, getString(R.string.permission_granted), AuroraBadges.Tone.SUCCESS)
        } else {
            AuroraBadges.apply(badge, getString(R.string.permission_denied), AuroraBadges.Tone.DANGER)
        }
    }

    private fun applyMiuiBadge(badge: TextView, granted: Boolean?) {
        when (granted) {
            true -> AuroraBadges.apply(badge, getString(R.string.permission_granted), AuroraBadges.Tone.SUCCESS)
            false -> AuroraBadges.apply(badge, getString(R.string.permission_denied), AuroraBadges.Tone.WARN)
            null -> AuroraBadges.apply(badge, getString(R.string.permission_unknown), AuroraBadges.Tone.NEUTRAL)
        }
    }

    private fun insertPlaceholder(token: String) {
        val editable = barkApiInput.text ?: return
        val start = barkApiInput.selectionStart.coerceAtLeast(0)
        val end = barkApiInput.selectionEnd.coerceAtLeast(0)
        val min = minOf(start, end)
        val max = maxOf(start, end)
        editable.replace(min, max, token)
        barkApiInput.setSelection(min + token.length)
        barkApiInput.requestFocus()
    }

    private fun sendTestForward() {
        if (isSendingTest) return
        val useScript = AgentStateStore.isCustomScriptEnabled(this)
        if (useScript) {
            if (AgentStateStore.getCustomScript(this).isBlank()) {
                Haptics.error(this)
                Toast.makeText(this, "请先编写并保存自定义脚本", Toast.LENGTH_SHORT).show()
                openScriptEditor()
                return
            }
        } else {
            val draftTemplate = barkApiInput.text?.toString()?.trim().orEmpty()
            val savedTemplate = AgentStateStore.getRemoteApiTemplate(this).trim()
            if (draftTemplate != savedTemplate) {
                Haptics.error(this)
                Toast.makeText(this, "当前 API 地址尚未保存，请先点击保存", Toast.LENGTH_SHORT).show()
                barkApiInput.requestFocus()
                return
            }
            if (!AgentStateStore.isValidHttpUrl(savedTemplate)) {
                Haptics.error(this)
                Toast.makeText(this, "请先保存有效的 API 地址", Toast.LENGTH_SHORT).show()
                barkApiInput.requestFocus()
                return
            }
        }
        Haptics.tick(this)

        isSendingTest = true
        sendTestForwardButton.isEnabled = false
        sendTestForwardButton.text = "发送中…"

        val testSms = IncomingSms.fromRaw(
            sender = "SMS-SENDER",
            body = "这是一条来自 SMS SENDER 的测试转发短信。",
            receivedAtMillis = System.currentTimeMillis(),
        )
        SmsDispatcher.dispatch(this, testSms, SmsSource.MANUAL) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                isSendingTest = false
                sendTestForwardButton.isEnabled = true
                sendTestForwardButton.text = "发送测试转发"
                renderConfigState()
                loadForwardAnalytics(animateCharts = true)
                val resultText = AgentStateStore.getLastForwardResult(this)
                if (resultText.isNotBlank()) {
                    Toast.makeText(this, "测试完成：$resultText", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun retryFailedMessagesNow() {
        if (isRetryingFailed) return
        if (!AgentStateStore.isForwardingConfigured(this)) {
            Haptics.error(this)
            if (AgentStateStore.isCustomScriptEnabled(this)) {
                Toast.makeText(this, "请先编写并保存自定义脚本", Toast.LENGTH_SHORT).show()
                openScriptEditor()
            } else {
                Toast.makeText(this, "请先保存有效的 API 地址", Toast.LENGTH_SHORT).show()
                barkApiInput.requestFocus()
            }
            return
        }
        Haptics.tick(this)
        isRetryingFailed = true
        retryFailedButton.isEnabled = false
        retryFailedButton.text = "重试中…"

        thread(name = "sms-manual-retry") {
            val total = runCatching { SmsDispatcher.retryPendingMessages(this, manual = true) }.getOrDefault(0)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                isRetryingFailed = false
                retryFailedButton.isEnabled = true
                retryFailedButton.text = "立即重试"
                renderConfigState()
                loadForwardAnalytics(animateCharts = false)
                if (currentTabIndex == TAB_HISTORY) {
                    checkPermissionAndLoadSms()
                }
                Toast.makeText(
                    this,
                    if (total > 0) "已触发 $total 条记录重试，结果见日志" else "当前没有待重试记录",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    // === Update Check ===
    private fun performUpdateCheck(isManual: Boolean) {
        if (isCheckingUpdate) return
        isCheckingUpdate = true
        updateCheckSpinner.visibility = View.VISIBLE
        updateStatusBadge.text = getString(R.string.update_status_checking)
        updateStatusBadge.setTextColor(getColor(R.color.aurora_text_secondary))

        val currentVersion = UpdateChecker.getCurrentVersionName(this)
        UpdateChecker.checkAsync(this, currentVersion) { result ->
            if (isFinishing || isDestroyed) return@checkAsync
            isCheckingUpdate = false
            updateCheckSpinner.visibility = View.GONE
            UpdatePreferences.markCheckedNow(this)

            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    latestAvailableUpdate = result.info
                    renderUpdateDownloadState(UpdateInstaller.inspectState(this, result.info))
                    EventLogStore.append(
                        this,
                        "更新",
                        LogCodes.UPDATE_AVAILABLE,
                        "发现新版本 ${result.info.tagName}（当前 v$currentVersion）",
                    )

                    val skipped = UpdatePreferences.getSkippedTag(this)
                    if (isManual || skipped != result.info.tagName) {
                        showUpdateDialog(result.info, isManual = isManual)
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    latestAvailableUpdate = null
                    updateStatusBadge.text = getString(R.string.update_status_latest)
                    updateStatusBadge.setTextColor(getColor(R.color.aurora_emerald))
                    if (isManual) {
                        Haptics.tick(this)
                        Toast.makeText(
                            this,
                            getString(R.string.update_toast_latest, result.currentVersion),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
                is UpdateCheckResult.Error -> {
                    updateStatusBadge.text = getString(R.string.update_status_failed)
                    updateStatusBadge.setTextColor(getColor(R.color.aurora_rose))
                    EventLogStore.append(this, "更新", LogCodes.ERR_UPDATE_CHECK, result.message)
                    if (isManual) {
                        Haptics.error(this)
                        Toast.makeText(this, result.message, Toast.LENGTH_SHORT).show()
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
                updateStatusBadge.text = getString(R.string.update_status_downloading, pct)
                updateStatusBadge.setTextColor(getColor(R.color.aurora_accent))
            }
            is UpdateInstaller.DownloadState.Paused -> {
                val pct = if (state.totalBytes > 0L) {
                    ((state.downloadedBytes * 100L) / state.totalBytes).toInt().coerceIn(0, 100)
                } else {
                    0
                }
                updateStatusBadge.text = getString(R.string.update_status_paused, pct)
                updateStatusBadge.setTextColor(getColor(R.color.aurora_amber))
            }
            is UpdateInstaller.DownloadState.Verifying -> {
                updateStatusBadge.text = getString(R.string.update_dialog_verifying)
                updateStatusBadge.setTextColor(getColor(R.color.aurora_accent))
            }
            is UpdateInstaller.DownloadState.Completed -> {
                updateStatusBadge.text = getString(R.string.update_status_ready_install, state.tagName)
                updateStatusBadge.setTextColor(getColor(R.color.aurora_emerald))
            }
            is UpdateInstaller.DownloadState.Failed,
            UpdateInstaller.DownloadState.Idle,
            -> {
                val available = latestAvailableUpdate
                if (available != null) {
                    updateStatusBadge.text =
                        getString(R.string.update_status_available, available.tagName)
                    updateStatusBadge.setTextColor(getColor(R.color.aurora_accent))
                }
            }
        }
    }

    private fun showUpdateDialog(info: UpdateInfo, isManual: Boolean) {
        UpdateDialogController.show(
            activity = this,
            info = info,
            isManual = isManual,
            onOpenUrl = { url -> openUrl(url) },
        )
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, R.string.update_open_failed, Toast.LENGTH_SHORT).show()
        }
    }

    // === Permissions ===
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == RUNTIME_PERMISSIONS_REQUEST_CODE) {
            KeepAliveService.start(this)
            refreshStatusIndicators()
            refreshCurrentTab()
            MiuiPermissionHelper.showNotificationSmsGuideIfNeeded(this)
        } else if (requestCode == REQUEST_READ_SMS_PERMISSION_TAB) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                loadSmsFromInbox()
            } else {
                emptyStateLayout.visibility = View.VISIBLE
                requestSmsPermissionButton.visibility = View.VISIBLE
            }
        }
    }

    private fun buildRequiredPermissions(): List<String> = buildList {
        add(Manifest.permission.RECEIVE_SMS)
        add(Manifest.permission.READ_SMS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun hasMissingStandardPermissions(): Boolean {
        return buildRequiredPermissions().any { permission ->
            checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestRequiredPermissionsIfNeeded() {
        val missingPermissions = buildRequiredPermissions().filter { permission ->
            checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
        }
        if (missingPermissions.isNotEmpty()) {
            requestPermissions(missingPermissions.toTypedArray(), RUNTIME_PERMISSIONS_REQUEST_CODE)
        }
    }

    // === Config save ===
    private fun saveBarkApiUrl() {
        val value = barkApiInput.text?.toString()?.trim().orEmpty()
        if (!isHttpUrl(value)) {
            Haptics.error(this)
            barkApiInputLayout.error = getString(R.string.bark_api_error)
            return
        }

        barkApiInputLayout.error = null
        AgentStateStore.saveRemoteApiTemplate(this, value)
        SmsInboxHelper.syncLatestObservedSmsIdAsync(this, onlyIfUnset = false)

        Haptics.success(this)
        EventLogStore.append(
            this,
            "配置",
            LogCodes.CFG_API_SAVED,
            getString(R.string.remote_api_saved_log),
        )
        Toast.makeText(this, R.string.remote_api_saved, Toast.LENGTH_SHORT).show()
        renderConfigState()
    }

    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:$packageName"))
        startActivity(intent)
    }

    private fun openMiuiNotificationSmsSettings() {
        // 权限已经开着时，旧逻辑会在引导检查里直接返回、没有任何反馈，
        // 看起来就是“点了没反应”。先给一句明确提示。
        if (MiuiPermissionHelper.hasNotificationSmsPermission(this) == true) {
            Toast.makeText(this, R.string.miui_notification_sms_granted, Toast.LENGTH_SHORT).show()
            return
        }
        MiuiPermissionHelper.resetGuided(this)
        MiuiPermissionHelper.showNotificationSmsGuideIfNeeded(this)
    }

    // === SMS History & Filter ===
    private fun setHistoryFilter(filter: Int) {
        currentFilter = filter
        historyFilterSegmented.setSelectedIndex(filter, notify = false)
        applyHistoryFilter()
    }

    private fun applyHistoryFilter() {
        val totalCount = allSmsItems.size
        val forwardedCount = allSmsItems.count { it.isForwarded }
        val unforwardedCount = allSmsItems.count { !it.isForwarded && !it.isIgnored }

        historyFilterSegmented.setItemLabel(0, if (totalCount > 0) "全部 ($totalCount)" else "全部")
        historyFilterSegmented.setItemLabel(1, if (totalCount > 0) "未转发 ($unforwardedCount)" else "未转发")
        historyFilterSegmented.setItemLabel(2, if (totalCount > 0) "已转发 ($forwardedCount)" else "已转发")

        val baseList = when (currentFilter) {
            FILTER_UNFORWARDED -> allSmsItems.filter { !it.isForwarded && !it.isIgnored }
            FILTER_FORWARDED -> allSmsItems.filter { it.isForwarded }
            else -> allSmsItems
        }
        val query = currentSearchQuery.lowercase(Locale.getDefault())
        visibleSmsItems = if (query.isEmpty()) {
            baseList
        } else {
            baseList.filter { item ->
                item.sender.lowercase(Locale.getDefault()).contains(query) ||
                    item.body.lowercase(Locale.getDefault()).contains(query)
            }
        }
        historyAdapter.updateItems(visibleSmsItems)
        emptyStateLayout.visibility = if (visibleSmsItems.isEmpty()) View.VISIBLE else View.GONE
        emptyStateText.text = when {
            query.isNotEmpty() && allSmsItems.isNotEmpty() -> "未找到匹配“$currentSearchQuery”的短信"
            allSmsItems.isNotEmpty() && currentFilter == FILTER_UNFORWARDED -> "暂无未转发短信"
            allSmsItems.isNotEmpty() && currentFilter == FILTER_FORWARDED -> "暂无已转发短信"
            else -> getString(R.string.sms_history_empty)
        }
        requestSmsPermissionButton.visibility = View.GONE
    }

    private fun checkPermissionAndLoadSms(forceReload: Boolean = true) {
        if (checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
            requestSmsPermissionButton.visibility = View.GONE
            if (!forceReload && hasLoadedSmsHistory) {
                applyHistoryFilter()
                return
            }
            if (forceReload && currentSearchQuery.isEmpty()) {
                smsLoadLimit = SMS_PAGE_SIZE
            }
            loadSmsFromInbox(limit = smsLoadLimit, silent = false)
        } else {
            hasLoadedSmsHistory = false
            hasMoreInboxSms = false
            allSmsItems = emptyList()
            visibleSmsItems = emptyList()
            historyAdapter.updateItems(emptyList())
            emptyStateLayout.visibility = View.VISIBLE
            requestSmsPermissionButton.visibility = View.VISIBLE
        }
    }

    private fun loadSmsFromInbox(limit: Int = SMS_PAGE_SIZE, silent: Boolean = false) {
        if (isLoadingSms) return
        isLoadingSms = true
        if (!silent) {
            loadingProgress.visibility = View.VISIBLE
            emptyStateLayout.visibility = View.GONE
        }
        val selectedSnapshot = allSmsItems.filter { it.isSelected }.map { it.id }.toSet()

        thread(name = "sms-inbox-loader") {
            // 读取全部转发记录（按 systemSmsId / 内容哈希取最新的一条，避免 90 天前的记录变回未转发）。
            val statusById = mutableMapOf<Long, Triple<String, String?, Long>>()
            val statusByHash = mutableMapOf<Int, Triple<String, String?, Long>>()
            runCatching {
                SmsAgentDatabase.get(this).smsMessageDao().getAllMessages().forEach { msg ->
                    val entry = Triple(msg.status, msg.lastError, msg.updatedAtMillis)
                    msg.systemSmsId?.let { id ->
                        val prev = statusById[id]
                        if (prev == null || msg.updatedAtMillis >= prev.third) {
                            statusById[id] = entry
                        }
                    }
                    val prevHash = statusByHash[msg.messageHash]
                    if (prevHash == null || msg.updatedAtMillis >= prevHash.third) {
                        statusByHash[msg.messageHash] = entry
                    }
                }
            }
            val ignoredIds = AgentStateStore.getIgnoredSmsIds(this)

            val list = mutableListOf<SmsHistoryItem>()
            var hasMore = false
            val uri = Uri.parse("content://sms/inbox")
            val projection = arrayOf("_id", "address", "body", "date", "read")
            try {
                contentResolver.query(uri, projection, null, null, "date DESC")?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow("_id")
                    val addressCol = cursor.getColumnIndexOrThrow("address")
                    val bodyCol = cursor.getColumnIndexOrThrow("body")
                    val dateCol = cursor.getColumnIndexOrThrow("date")
                    val readCol = cursor.getColumnIndexOrThrow("read")

                    while (cursor.moveToNext()) {
                        if (list.size >= limit) {
                            hasMore = true
                            break
                        }
                        val id = cursor.getLong(idCol)
                        val sender = cursor.getString(addressCol).orEmpty()
                        val body = cursor.getString(bodyCol).orEmpty()
                        val timestamp = cursor.getLong(dateCol)
                        val isRead = cursor.getInt(readCol) == 1
                        val hash = (sender.ifBlank { "未知号码" } + body).hashCode()
                        val statusEntry = statusById[id] ?: statusByHash[hash]
                        val isForwarded: Boolean
                        val isIgnored: Boolean
                        val forwardStatus: String?
                        val forwardError: String?
                        when {
                            statusEntry?.first == SmsForwardStatus.SENT -> {
                                isForwarded = true
                                isIgnored = false
                                forwardStatus = SmsForwardStatus.SENT
                                forwardError = null
                            }
                            id in ignoredIds -> {
                                isForwarded = false
                                isIgnored = true
                                forwardStatus = SmsForwardStatus.SKIPPED
                                forwardError = MANUAL_IGNORE_REASON
                            }
                            statusEntry?.first == SmsForwardStatus.SKIPPED -> {
                                isForwarded = false
                                isIgnored = true
                                forwardStatus = SmsForwardStatus.SKIPPED
                                forwardError = statusEntry.second
                            }
                            else -> {
                                isForwarded = false
                                isIgnored = false
                                forwardStatus = statusEntry?.first
                                forwardError = statusEntry?.second
                            }
                        }
                        list.add(
                            SmsHistoryItem(
                                id = id,
                                sender = sender,
                                body = body,
                                timestamp = timestamp,
                                isRead = isRead,
                                isSelected = id in selectedSnapshot,
                                isForwarded = isForwarded,
                                isIgnored = isIgnored,
                                forwardStatus = forwardStatus,
                                forwardError = forwardError,
                            ),
                        )
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            runOnUiThread {
                isLoadingSms = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                loadingProgress.visibility = View.GONE
                hasLoadedSmsHistory = true
                hasMoreInboxSms = hasMore
                allSmsItems = list
                applyHistoryFilter()
            }
        }
    }

    private fun updateForwardButtonState(selectedCount: Int) {
        if (selectedCount > 0) {
            val allSelectedIgnored = historyAdapter.getSelectedItems().let {
                it.isNotEmpty() && it.all { item -> item.isIgnored }
            }
            when {
                currentFilter == FILTER_UNFORWARDED -> {
                    ignoreSelectedButton.visibility = View.VISIBLE
                    ignoreSelectedButton.text = getString(
                        R.string.sms_history_ignore_selected,
                        selectedCount,
                    )
                }
                currentFilter == FILTER_ALL && allSelectedIgnored -> {
                    ignoreSelectedButton.visibility = View.VISIBLE
                    ignoreSelectedButton.text = getString(
                        R.string.sms_history_unignore_selected,
                        selectedCount,
                    )
                }
                else -> {
                    ignoreSelectedButton.visibility = View.GONE
                }
            }
            forwardSelectedButton.isEnabled = true
            forwardSelectedButton.text = getString(R.string.sms_history_forward_selected, selectedCount)
            forwardSelectedButton.setTextColor(getColor(R.color.aurora_cta_text))
        } else {
            ignoreSelectedButton.visibility = View.GONE
            forwardSelectedButton.isEnabled = false
            forwardSelectedButton.text = getString(
                if (currentFilter == FILTER_UNFORWARDED) {
                    R.string.sms_history_action_none
                } else {
                    R.string.sms_history_forward_none
                },
            )
            forwardSelectedButton.setTextColor(getColor(R.color.aurora_text_secondary))
        }

        isAllSelected = selectedCount > 0 && selectedCount == visibleSmsItems.size
        selectAllTextButton.text = getString(
            if (isAllSelected) R.string.sms_history_unselect_all else R.string.sms_history_select_all,
        )
    }

    private fun toggleIgnoreSelectedSms() {
        val selected = historyAdapter.getSelectedItems()
        if (selected.isEmpty()) return

        val allSelectedIgnored = selected.all { it.isIgnored }
        if (!allSelectedIgnored && currentFilter != FILTER_UNFORWARDED) return
        if (allSelectedIgnored) {
            val ids = selected.map { it.id }
            val idSet = ids.toSet()
            historyAdapter.selectAll(false)
            thread(name = "sms-ignore-update") {
                runCatching {
                    AgentStateStore.removeIgnoredSmsIds(this, ids)
                    val dao = SmsAgentDatabase.get(this).smsMessageDao()
                    ids.forEach { id ->
                        dao.deleteBySystemSmsIdAndStatus(id, SmsForwardStatus.SKIPPED)
                    }
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    allSmsItems.forEach { item ->
                        if (item.id in idSet) {
                            item.isIgnored = false
                            item.forwardStatus = null
                            item.forwardError = null
                            item.isSelected = false
                            item.isDetailExpanded = false
                        }
                    }
                    applyHistoryFilter()
                    loadForwardAnalytics(animateCharts = false)
                    Haptics.tick(this)
                    Toast.makeText(this, "已取消忽略 ${ids.size} 条短信", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }

        val targets = selected.filter { !it.isForwarded && !it.isIgnored }
        if (targets.isEmpty()) {
            Haptics.tick(this)
            Toast.makeText(this, "所选短信均已转发，无需忽略", Toast.LENGTH_SHORT).show()
            historyAdapter.selectAll(false)
            return
        }

        val targetIds = targets.map { it.id }
        val targetIdSet = targetIds.toSet()
        thread(name = "sms-ignore-update") {
            runCatching {
                AgentStateStore.addIgnoredSmsIds(this, targetIds)
                val dao = SmsAgentDatabase.get(this).smsMessageDao()
                val now = System.currentTimeMillis()
                val fromStatuses = listOf(SmsForwardStatus.PENDING, SmsForwardStatus.FAILED)
                targetIds.forEach { id ->
                    dao.updateStatusBySystemSmsId(
                        systemSmsId = id,
                        fromStatuses = fromStatuses,
                        newStatus = SmsForwardStatus.SKIPPED,
                        reason = MANUAL_IGNORE_REASON,
                        updatedAtMillis = now,
                    )
                }
                EventLogStore.append(
                    this,
                    "已忽略",
                    LogCodes.FORWARD_SKIPPED,
                    "已手动忽略 ${targetIds.size} 条历史短信转发",
                )
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allSmsItems.forEach { item ->
                    if (item.id in targetIdSet) {
                        item.isIgnored = true
                        item.forwardStatus = SmsForwardStatus.SKIPPED
                        item.forwardError = MANUAL_IGNORE_REASON
                        item.isSelected = false
                        item.isDetailExpanded = false
                    } else {
                        item.isSelected = false
                    }
                }
                applyHistoryFilter()
                loadForwardAnalytics(animateCharts = false)
                Haptics.success(this)
                Toast.makeText(this, "已忽略 ${targetIds.size} 条短信转发", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun forwardSelectedSms() {
        val selected = historyAdapter.getSelectedItems()
        if (selected.isEmpty()) return

        AgentStateStore.removeIgnoredSmsIds(this, selected.map { it.id })

        selected.forEach { item ->
            val incomingSms = IncomingSms.fromRaw(
                sender = item.sender,
                body = item.body,
                receivedAtMillis = item.timestamp,
                systemSmsId = item.id,
            )
            SmsDispatcher.dispatch(this, incomingSms, SmsSource.MANUAL) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        loadForwardAnalytics(animateCharts = false)
                        if (currentTabIndex == TAB_HISTORY) {
                            checkPermissionAndLoadSms()
                        }
                    }
                }
            }
        }

        Toast.makeText(
            this,
            getString(R.string.sms_history_forward_trigger_toast, selected.size),
            Toast.LENGTH_LONG,
        ).show()

        historyAdapter.selectAll(false)
    }

    // === Console ===
    private fun renderConsole(scrollToBottom: Boolean = true) {
        val raw = EventLogStore.getConsoleText(this)
        if (raw.isBlank()) {
            consoleOutput.gravity = Gravity.CENTER
            consoleOutput.typeface = Typeface.SANS_SERIF
            consoleOutput.textSize = 13f
            consoleOutput.setTextColor(getColor(R.color.aurora_text_tertiary))
            consoleOutput.text = getString(R.string.console_empty)
        } else {
            consoleOutput.gravity = Gravity.TOP or Gravity.START
            consoleOutput.typeface = Typeface.MONOSPACE
            consoleOutput.textSize = 11.5f
            consoleOutput.setTextColor(getColor(R.color.console_text))
            consoleOutput.text = LogFormatter.format(this, raw)
            if (scrollToBottom) {
                consoleScroll.post { consoleScroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
    }

    private fun appendManualInput() {
        val text = consoleInput.text?.toString()?.trim().orEmpty()
        if (text.isBlank()) return
        Haptics.tick(this)
        EventLogStore.append(this, "备注", LogCodes.USER_NOTE, text)
        consoleInput.text?.clear()
        renderConsole(scrollToBottom = true)
    }

    private fun copyConsole() {
        val text = EventLogStore.getConsoleText(this)
        if (text.isBlank()) {
            Toast.makeText(this, R.string.console_empty, Toast.LENGTH_SHORT).show()
            return
        }
        ClipboardHelper.copy(
            context = this,
            label = getString(R.string.console_title),
            text = text,
            toastMessage = getString(R.string.console_copied),
        )
    }

    private fun clearConsole() {
        if (EventLogStore.getConsoleText(this).isBlank()) {
            Toast.makeText(this, R.string.console_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val dialog = AuroraDialogs.builder(this)
            .setTitle("清空调试日志")
            .setMessage("确定清空当前全部本地调试日志吗？此操作不可撤销。")
            .setPositiveButton("清空") { _, _ ->
                Haptics.confirm(this)
                EventLogStore.clear(this)
                renderConsole(scrollToBottom = false)
                Toast.makeText(this, "日志已清空", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消") { _, _ ->
                Haptics.tick(this)
            }
            .show()
        AuroraDialogs.style(dialog, this, destructivePositive = true)
    }

    private fun exportConsole() {
        val text = EventLogStore.getExportText(this)
        if (text.isBlank()) {
            Toast.makeText(this, R.string.console_export_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val timestamp = TimeFormatter.format(System.currentTimeMillis())
            .replace(" ", "_")
            .replace(":", "-")
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(
                Intent.EXTRA_TITLE,
                getString(R.string.console_export_default_name, timestamp),
            )
        }
        startActivityForResult(intent, REQUEST_EXPORT_LOG_TAB)
    }

    private fun showConfigBackupDialog() {
        val dialog = AuroraDialogs.builder(this)
            .setTitle("配置备份与导入")
            .setMessage("可将当前 Webhook 模板、自定义脚本、应用通知规则及偏好设置导出为 JSON 文件，或从已有备份恢复。")
            .setPositiveButton("导出配置") { _, _ ->
                Haptics.tick(this)
                exportConfigBackup()
            }
            .setNegativeButton("导入配置") { _, _ ->
                Haptics.tick(this)
                importConfigBackup()
            }
            .setNeutralButton("取消") { _, _ ->
                Haptics.tick(this)
            }
            .show()
        AuroraDialogs.style(dialog, this)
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
        startActivityForResult(intent, REQUEST_EXPORT_CONFIG)
    }

    private fun importConfigBackup() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
        }
        startActivityForResult(intent, REQUEST_IMPORT_CONFIG)
    }

    private fun saveConfigBackupToUri(targetUri: Uri) {
        val json = runCatching { ConfigBackupManager.exportJson(this) }.getOrNull()
        if (json.isNullOrBlank()) {
            Haptics.error(this)
            Toast.makeText(this, "导出配置失败", Toast.LENGTH_SHORT).show()
            return
        }
        val success = runCatching {
            contentResolver.openOutputStream(targetUri)?.bufferedWriter(Charsets.UTF_8).use { writer ->
                requireNotNull(writer) { "output stream unavailable" }
                writer.write(json)
            }
        }.isSuccess
        if (success) Haptics.success(this) else Haptics.error(this)
        Toast.makeText(
            this,
            if (success) "配置备份已导出" else "导出配置失败",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun readConfigBackupFromUri(sourceUri: Uri) {
        runCatching {
            val raw = contentResolver.openInputStream(sourceUri)?.bufferedReader(Charsets.UTF_8).use { reader ->
                requireNotNull(reader) { "input stream unavailable" }
                reader.readText()
            }
            ConfigBackupManager.importJson(this, raw)
        }.onSuccess { result ->
            Haptics.success(this)
            Toast.makeText(this, result.summary, Toast.LENGTH_LONG).show()
            if (result.themeChanged) {
                ThemePreferences.applySavedMode(this)
                recreate()
            } else {
                barkApiInput.setText(AgentStateStore.getRemoteApiTemplate(this))
                themeSegmented.setSelectedIndex(themeModeToIndex(ThemePreferences.getThemeMode(this)), notify = false)
                hapticsSwitch.isChecked = Haptics.isEnabled(this)
                autoCheckUpdateSwitch.isChecked = UpdatePreferences.isAutoCheckEnabled(this)
                renderConfigState()
                renderAboutState()
                refreshStatusIndicators()
            }
        }.onFailure { throwable ->
            Haptics.error(this)
            Toast.makeText(
                this,
                "导入失败：${throwable.message ?: "备份文件格式无效"}",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val targetUri = data?.data ?: return
        when (requestCode) {
            REQUEST_EXPORT_LOG_TAB -> saveConsoleToUri(targetUri)
            REQUEST_EXPORT_CONFIG -> saveConfigBackupToUri(targetUri)
            REQUEST_IMPORT_CONFIG -> readConfigBackupFromUri(targetUri)
        }
    }

    private fun saveConsoleToUri(targetUri: Uri) {
        val text = EventLogStore.getExportText(this)
        if (text.isBlank()) {
            Toast.makeText(this, R.string.console_export_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val success = runCatching {
            contentResolver.openOutputStream(targetUri)?.bufferedWriter(Charsets.UTF_8).use { writer ->
                requireNotNull(writer) { "output stream unavailable" }
                writer.write(text)
            }
        }.isSuccess
        if (success) Haptics.success(this) else Haptics.error(this)
        Toast.makeText(
            this,
            if (success) R.string.console_export_success else R.string.console_export_failed,
            Toast.LENGTH_SHORT,
        ).show()
    }

    // === Helpers ===
    private fun hasReceiveSmsPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

    private fun hasReadSmsPermission(): Boolean =
        checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    private fun hasPostNotificationsPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun isHttpUrl(value: String): Boolean = AgentStateStore.isValidHttpUrl(value)

    private companion object {
        private const val TAB_CONFIG = 0
        private const val TAB_HISTORY = 1
        private const val TAB_CONSOLE = 2
        private const val TAB_ABOUT = 3

        private const val FILTER_ALL = 0
        private const val FILTER_UNFORWARDED = 1
        private const val FILTER_FORWARDED = 2

        private const val SMS_PAGE_SIZE = 300
        private const val MANUAL_IGNORE_REASON = "已手动忽略转发，不计入未转发数量"

        private const val KEY_CURRENT_TAB = "current_tab"

        private const val RUNTIME_PERMISSIONS_REQUEST_CODE = 1001
        private const val REQUEST_READ_SMS_PERMISSION_TAB = 2002
        private const val REQUEST_EXPORT_LOG_TAB = 2003
        private const val REQUEST_EXPORT_CONFIG = 2004
        private const val REQUEST_IMPORT_CONFIG = 2005
    }
}
