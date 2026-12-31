package com.smsagent

import android.Manifest
import android.animation.ObjectAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.liquidglass.LiquidGlassTabBar
import com.smsagent.data.SmsAgentDatabase
import com.smsagent.data.SmsForwardStatus
import com.smsagent.dispatcher.SmsDispatcher
import com.smsagent.keepalive.KeepAliveService
import com.smsagent.observer.SmsObserver
import com.smsagent.state.AgentStateStore
import com.smsagent.state.EventLogStore
import com.smsagent.ui.AboutTabController
import com.smsagent.ui.AntigravityParticleView
import com.smsagent.ui.AppleLiquidGlassTabBar
import com.smsagent.ui.AuroraBackgroundView
import com.smsagent.ui.ConfigTabController
import com.smsagent.ui.ConsoleTabController
import com.smsagent.ui.Haptics
import com.smsagent.ui.HistoryTabController
import com.smsagent.ui.MotionUtils
import com.smsagent.ui.SystemBarHelper
import com.smsagent.ui.ThemePreferences
import com.smsagent.util.MiuiPermissionHelper
import com.smsagent.util.RuntimePermissionHelper
import com.smsagent.worker.KeepAliveWorker
import java.util.Calendar
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Slim shell activity coordinating top chrome, Liquid Glass bottom navigation,
 * animated aurora/particles, live foreground event refresh, permissions, and the 4 tab controllers.
 */
class MainActivity : AppCompatActivity() {

    // Top bar
    private lateinit var topBarTitle: TextView
    private lateinit var statusPill: View
    private lateinit var statusPillDot: View
    private lateinit var statusPillText: TextView
    private lateinit var historyTopActions: View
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

    // Tab controllers
    private lateinit var configController: ConfigTabController
    private lateinit var historyController: HistoryTabController
    private lateinit var consoleController: ConsoleTabController
    private lateinit var aboutController: AboutTabController

    // Motion & live foreground refresh
    private var statusDotPulse: ObjectAnimator? = null
    private var heroDotPulse: ObjectAnimator? = null
    private var lastKeyboardVisible = false
    private var tapDownX: Float = 0f
    private var tapDownY: Float = 0f
    private var tapDownMillis: Long = 0L
    private var pendingPermissionRequest: RuntimePermissionHelper.PendingRequest? = null

    private val liveRefreshHandler = Handler(Looper.getMainLooper())
    private val logRefreshRunnable = Runnable {
        if (!isFinishing && !isDestroyed && currentTabIndex == TAB_CONSOLE) {
            consoleController.renderConsole(scrollToBottom = true)
        }
    }
    private val forwardRefreshRunnable = Runnable {
        if (isFinishing || isDestroyed) return@Runnable
        loadForwardAnalytics(animateCharts = false)
        when (currentTabIndex) {
            TAB_CONFIG -> configController.render()
            TAB_HISTORY -> historyController.refreshSilentlyIfLoaded()
        }
    }
    private val aboutRecheckRunnable = Runnable {
        if (!isFinishing && !isDestroyed && currentTabIndex == TAB_ABOUT) {
            aboutController.render()
        }
    }
    private val eventLogListener: () -> Unit = {
        liveRefreshHandler.removeCallbacks(logRefreshRunnable)
        liveRefreshHandler.postDelayed(logRefreshRunnable, LIVE_REFRESH_DEBOUNCE_MS)
    }
    private val forwardListener: () -> Unit = {
        liveRefreshHandler.removeCallbacks(forwardRefreshRunnable)
        liveRefreshHandler.postDelayed(forwardRefreshRunnable, LIVE_REFRESH_DEBOUNCE_MS)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemePreferences.applySavedMode(this)
        super.onCreate(savedInstanceState)
        SystemBarHelper.applyEdgeToEdge(this)
        setContentView(R.layout.activity_main)

        initControllers()
        bindViews()
        setupTopBarActions()
        configController.setup()
        historyController.setup()
        consoleController.setup()
        aboutController.setup()
        setupNavigation()
        setupKeyboardHandling()
        setupPulseAnimators()

        requestRequiredPermissionsIfNeeded(userInitiated = false)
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

        aboutController.maybeAutoCheckUpdate()
        configController.armForwardHaptics()
    }

    private fun initControllers() {
        configController = ConfigTabController(
            activity = this,
            onRefreshStatusIndicators = { refreshStatusIndicators() },
            onRequestPermissions = { requestRequiredPermissionsIfNeeded(userInitiated = true) },
            onReloadAnalytics = { animate -> loadForwardAnalytics(animateCharts = animate) },
            onHistoryUpdated = {
                if (currentTabIndex == TAB_HISTORY) {
                    historyController.refresh(forceReload = true)
                } else {
                    historyController.refreshSilentlyIfLoaded()
                }
            },
            onOpenAppSettings = { openAppSettings() },
            onOpenMiuiSettings = { openMiuiNotificationSmsSettings() },
            hasSmsPermissions = { hasReceiveSmsPermission() && hasReadSmsPermission() },
            hasPostNotificationsPermission = { hasPostNotificationsPermission() },
        )
        historyController = HistoryTabController(
            activity = this,
            onReloadAnalytics = { animate -> loadForwardAnalytics(animateCharts = animate) },
            onRequestReadSmsPermission = {
                requestRuntimePermissions(
                    permissions = listOf(
                        Manifest.permission.RECEIVE_SMS,
                        Manifest.permission.READ_SMS,
                    ),
                    requestCode = REQUEST_READ_SMS_PERMISSION_TAB,
                    userInitiated = true,
                )
            },
        )
        consoleController = ConsoleTabController(
            activity = this,
            requestExportLogCode = REQUEST_EXPORT_LOG_TAB,
            onReloadAnalytics = { animate -> loadForwardAnalytics(animateCharts = animate) },
        )
        aboutController = AboutTabController(
            activity = this,
            requestExportConfigCode = REQUEST_EXPORT_CONFIG,
            requestImportConfigCode = REQUEST_IMPORT_CONFIG,
            hasReceiveSmsPermission = { hasReceiveSmsPermission() },
            hasReadSmsPermission = { hasReadSmsPermission() },
            hasPostNotificationsPermission = { hasPostNotificationsPermission() },
            onRequestPermission = { permission ->
                requestRuntimePermissions(
                    permissions = listOf(permission),
                    requestCode = RUNTIME_PERMISSIONS_REQUEST_CODE,
                    userInitiated = true,
                )
            },
            onOpenAppSettings = { openAppSettings() },
            onOpenMiuiSettings = { openMiuiNotificationSmsSettings() },
            onConfigImported = {
                configController.syncApiInputFromStore()
                configController.render()
                refreshStatusIndicators()
            },
        )
    }

    private fun bindViews() {
        topBarTitle = findViewById(R.id.topBarTitle)
        statusPill = findViewById(R.id.statusPill)
        statusPillDot = findViewById(R.id.statusPillDot)
        statusPillText = findViewById(R.id.statusPillText)
        historyTopActions = findViewById(R.id.historyTopActions)
        consoleTopActions = findViewById(R.id.consoleTopActions)

        tabConfigContainer = findViewById(R.id.tabConfigContainer)
        tabHistoryContainer = findViewById(R.id.tabHistoryContainer)
        tabConsoleContainer = findViewById(R.id.tabConsoleContainer)
        tabStatusContainer = findViewById(R.id.tabStatusContainer)
        auroraBackgroundView = findViewById(R.id.auroraBackgroundView)
        antigravityParticleView = findViewById(R.id.antigravityParticleView)
        liquidGlassNavBar = findViewById(R.id.liquidGlassNavBar)

        configController.bindViews()
        historyController.bindViews()
        consoleController.bindViews()
        aboutController.bindViews()
    }

    private fun setupTopBarActions() {
        statusPill.setOnClickListener {
            Haptics.tick(this)
            when {
                !hasReceiveSmsPermission() || !hasReadSmsPermission() || !hasPostNotificationsPermission() ->
                    requestRequiredPermissionsIfNeeded(userInitiated = true)
                !AgentStateStore.isForwardingConfigured(this) ->
                    configController.focusMissingConfig()
                else ->
                    Toast.makeText(this, "短信监听服务运行中", Toast.LENGTH_SHORT).show()
            }
        }
        MotionUtils.attachPressSpring(statusPill, pressedScale = 0.95f)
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
        aboutController.onStart()
        EventLogStore.addListener(eventLogListener)
        SmsDispatcher.addForwardListener(forwardListener)
    }

    override fun onStop() {
        EventLogStore.removeListener(eventLogListener)
        SmsDispatcher.removeForwardListener(forwardListener)
        liveRefreshHandler.removeCallbacks(logRefreshRunnable)
        liveRefreshHandler.removeCallbacks(forwardRefreshRunnable)
        liveRefreshHandler.removeCallbacks(aboutRecheckRunnable)
        aboutController.onStop()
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
        liveRefreshHandler.removeCallbacks(aboutRecheckRunnable)
        liveRefreshHandler.postDelayed(aboutRecheckRunnable, 1500L)
    }

    override fun onPause() {
        liveRefreshHandler.removeCallbacks(aboutRecheckRunnable)
        liquidGlassNavBar.enableDynamicBackground = false
        auroraBackgroundView.pauseMotion()
        antigravityParticleView.pauseMotion()
        statusDotPulse?.pause()
        heroDotPulse?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        liveRefreshHandler.removeCallbacksAndMessages(null)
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

    private fun setupPulseAnimators() {
        statusDotPulse = MotionUtils.createPulseAnimator(statusPillDot)
        heroDotPulse = MotionUtils.createPulseAnimator(configController.onlineDotView)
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
            historyController.updateKeyboardPadding(keyboardVisible)
            // 日志页的输入框平时底部留 96dp 给底栏；键盘出来后只留 12dp。
            val consolePaddingBottom = ((if (keyboardVisible) 12 else 96) * density).toInt()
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
        // 程序切页（重建后恢复选中页）也要同步 tabBar 的选中态，避免底栏高亮错位。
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
                configController.render()
                tabConfigContainer.post { updateConfigBottomPadding() }
                if (animate) {
                    configController.animateIn()
                }
            }
            TAB_HISTORY -> historyController.refresh(forceReload = false)
            TAB_CONSOLE -> {
                consoleController.renderConsole()
                if (animate) {
                    consoleController.animateIn()
                }
            }
            TAB_ABOUT -> {
                aboutController.render()
                if (animate) {
                    aboutController.animateIn()
                }
            }
        }
    }

    private fun refreshCurrentTab(animate: Boolean = false) {
        when (currentTabIndex) {
            TAB_CONFIG -> configController.render()
            TAB_HISTORY -> historyController.refresh(forceReload = false)
            TAB_CONSOLE -> {
                consoleController.renderConsole()
                if (animate) consoleController.animateIn()
            }
            TAB_ABOUT -> aboutController.render()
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
                configController.onAnalyticsLoaded(
                    todayCount = todayCount,
                    rateText = rateText,
                    slotList = slotList,
                    pendingOrFailedTotal = pendingOrFailedTotal,
                    animateCharts = animateCharts,
                )
                consoleController.onAnalyticsLoaded(
                    total24h = total24h,
                    slotList = slotList,
                    animateCharts = animateCharts,
                )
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
                configController.onlineDotView.setBackgroundResource(R.drawable.status_dot_warn)
                statusPillText.text = getString(R.string.status_missing_perm)
                statusPillText.setTextColor(getColor(R.color.aurora_rose))
            }
            !hasForwardConfig -> {
                statusPill.setBackgroundResource(R.drawable.status_pill_warn)
                statusPillDot.setBackgroundResource(R.drawable.status_dot_warn)
                configController.onlineDotView.setBackgroundResource(R.drawable.status_dot_warn)
                statusPillText.text = getString(R.string.status_unconfigured)
                statusPillText.setTextColor(getColor(R.color.aurora_amber))
            }
            else -> {
                statusPill.setBackgroundResource(R.drawable.pill_emerald)
                statusPillDot.setBackgroundResource(R.drawable.status_dot_ok)
                configController.onlineDotView.setBackgroundResource(R.drawable.status_dot_ok)
                statusPillText.text = getString(R.string.status_running)
                statusPillText.setTextColor(getColor(R.color.aurora_emerald))
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val pending = pendingPermissionRequest
        if (pending?.requestCode == requestCode) {
            pendingPermissionRequest = null
        }
        val openedSettings = RuntimePermissionHelper.handleResult(
            activity = this,
            pending = pending,
            requestCode = requestCode,
            permissions = permissions,
            grantResults = grantResults,
        )
        if (requestCode == RUNTIME_PERMISSIONS_REQUEST_CODE) {
            KeepAliveService.start(this)
            refreshStatusIndicators()
            refreshCurrentTab()
            if (!openedSettings) {
                MiuiPermissionHelper.showNotificationSmsGuideIfNeeded(this)
            }
        } else if (requestCode == REQUEST_READ_SMS_PERMISSION_TAB) {
            val readGranted = hasReadSmsPermission()
            if (readGranted || hasReceiveSmsPermission()) {
                KeepAliveService.start(this)
            }
            refreshStatusIndicators()
            historyController.onReadSmsPermissionResult(readGranted)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val targetUri = data?.data ?: return
        when (requestCode) {
            REQUEST_EXPORT_LOG_TAB -> consoleController.saveConsoleToUri(targetUri)
            REQUEST_EXPORT_CONFIG -> aboutController.saveConfigBackupToUri(targetUri)
            REQUEST_IMPORT_CONFIG -> aboutController.readConfigBackupFromUri(targetUri)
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

    private fun requestRequiredPermissionsIfNeeded(userInitiated: Boolean = false) {
        requestRuntimePermissions(
            permissions = buildRequiredPermissions(),
            requestCode = RUNTIME_PERMISSIONS_REQUEST_CODE,
            userInitiated = userInitiated,
        )
    }

    private fun requestRuntimePermissions(
        permissions: List<String>,
        requestCode: Int,
        userInitiated: Boolean,
    ) {
        pendingPermissionRequest = RuntimePermissionHelper.requestOrOpenSettings(
            activity = this,
            permissions = permissions,
            requestCode = requestCode,
            userInitiated = userInitiated,
        )
    }

    private fun openAppSettings() {
        RuntimePermissionHelper.openAppPermissionSettings(this)
    }

    private fun openMiuiNotificationSmsSettings() {
        if (MiuiPermissionHelper.hasNotificationSmsPermission(this) == true) {
            Toast.makeText(this, R.string.miui_notification_sms_granted, Toast.LENGTH_SHORT).show()
            return
        }
        MiuiPermissionHelper.resetGuided(this)
        MiuiPermissionHelper.showNotificationSmsGuideIfNeeded(this)
    }

    private fun hasReceiveSmsPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

    private fun hasReadSmsPermission(): Boolean =
        checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    private fun hasPostNotificationsPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private companion object {
        private const val TAB_CONFIG = 0
        private const val TAB_HISTORY = 1
        private const val TAB_CONSOLE = 2
        private const val TAB_ABOUT = 3

        private const val LIVE_REFRESH_DEBOUNCE_MS = 300L
        private const val KEY_CURRENT_TAB = "current_tab"

        private const val RUNTIME_PERMISSIONS_REQUEST_CODE = 1001
        private const val REQUEST_READ_SMS_PERMISSION_TAB = 2002
        private const val REQUEST_EXPORT_LOG_TAB = 2003
        private const val REQUEST_EXPORT_CONFIG = 2004
        private const val REQUEST_IMPORT_CONFIG = 2005
    }
}
