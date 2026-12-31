package com.smsagent.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Telephony
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.smsagent.R
import com.smsagent.SmsHistoryAdapter
import com.smsagent.SmsHistoryItem
import com.smsagent.data.SmsAgentDatabase
import com.smsagent.data.SmsForwardStatus
import com.smsagent.dispatcher.SmsDispatcher
import com.smsagent.dispatcher.SmsSource
import com.smsagent.sms.IncomingSms
import com.smsagent.sms.SimSlotHelper
import com.smsagent.state.AgentStateStore
import com.smsagent.state.EventLogStore
import com.smsagent.state.LogCodes
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Manages Tab 1 (History): SMS inbox pagination with targeted batched Room lookups,
 * dual-SIM slot preservation, app notification forwarding history, filtering, search,
 * ignore-forwarding actions, and manual resend.
 */
class HistoryTabController(
    private val activity: AppCompatActivity,
    private val onReloadAnalytics: (animateCharts: Boolean) -> Unit,
    private val onRequestReadSmsPermission: () -> Unit,
) {

    private lateinit var selectAllTextButton: TextView
    private lateinit var refreshHistoryButton: ImageButton
    private lateinit var historyFilterSegmented: AuroraSegmentedControl
    private lateinit var smsSearchInput: EditText
    private lateinit var smsSearchClearBtn: TextView
    private lateinit var smsRecyclerView: RecyclerView
    private lateinit var emptyStateLayout: View
    private lateinit var emptyStateText: TextView
    private lateinit var requestSmsPermissionButton: MaterialButton
    private lateinit var loadingProgress: ProgressBar
    private lateinit var forwardPillContainer: View
    private lateinit var ignoreSelectedButton: MaterialButton
    private lateinit var forwardSelectedButton: MaterialButton
    private lateinit var historyAdapter: SmsHistoryAdapter

    private var allSmsItems: List<SmsHistoryItem> = emptyList()
    private var notificationItems: List<SmsHistoryItem> = emptyList()
    private var visibleItems: List<SmsHistoryItem> = emptyList()
    private var currentFilter: Int = FILTER_ALL
    private var currentSearchQuery: String = ""
    private var isAllSelected: Boolean = false
    private var hasLoadedHistory: Boolean = false
    private var lastLoadedWithSmsPermission: Boolean = false
    private var isLoadingHistory: Boolean = false
    private var smsLoadLimit: Int = SMS_PAGE_SIZE
    private var hasMoreInboxSms: Boolean = false

    fun bindViews() {
        selectAllTextButton = activity.findViewById(R.id.selectAllTextButton)
        refreshHistoryButton = activity.findViewById(R.id.refreshHistoryButton)
        historyFilterSegmented = activity.findViewById(R.id.historyFilterSegmented)
        smsSearchInput = activity.findViewById(R.id.smsSearchInput)
        smsSearchClearBtn = activity.findViewById(R.id.smsSearchClearBtn)
        smsRecyclerView = activity.findViewById(R.id.smsRecyclerView)
        emptyStateLayout = activity.findViewById(R.id.emptyStateLayout)
        emptyStateText = activity.findViewById(R.id.emptyStateText)
        requestSmsPermissionButton = activity.findViewById(R.id.requestSmsPermissionButton)
        loadingProgress = activity.findViewById(R.id.loadingProgress)
        forwardPillContainer = activity.findViewById(R.id.forwardPillContainer)
        ignoreSelectedButton = activity.findViewById(R.id.ignoreSelectedButton)
        forwardSelectedButton = activity.findViewById(R.id.forwardSelectedButton)
    }

    fun setup() {
        smsRecyclerView.layoutManager = LinearLayoutManager(activity)
        historyAdapter = SmsHistoryAdapter(emptyList()) { selectedCount ->
            updateForwardButtonState(selectedCount)
        }
        smsRecyclerView.adapter = historyAdapter
        smsRecyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || isLoadingHistory || currentFilter == FILTER_NOTIFICATIONS || !hasMoreInboxSms) {
                    return
                }
                val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return
                val total = lm.itemCount
                val lastVisible = lm.findLastVisibleItemPosition()
                if (total > 0 && lastVisible >= total - 15) {
                    smsLoadLimit += SMS_PAGE_SIZE
                    loadHistory(limit = smsLoadLimit, silent = true)
                }
            }
        })

        historyFilterSegmented.setItems(
            labels = listOf("全部", "未转发", "已转发", "通知"),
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
                if (
                    currentSearchQuery.isNotEmpty() &&
                    currentFilter != FILTER_NOTIFICATIONS &&
                    hasMoreInboxSms &&
                    !isLoadingHistory &&
                    hasReadSmsPermission()
                ) {
                    smsLoadLimit = Int.MAX_VALUE
                    loadHistory(limit = smsLoadLimit, silent = true)
                }
                applyHistoryFilter()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        smsSearchClearBtn.setOnClickListener {
            Haptics.tick(activity)
            smsSearchInput.text?.clear()
        }

        selectAllTextButton.setOnClickListener {
            if (visibleItems.isEmpty()) return@setOnClickListener
            Haptics.detent(activity)
            historyAdapter.selectAll(!isAllSelected)
        }
        refreshHistoryButton.setOnClickListener {
            Haptics.tick(activity)
            refresh(forceReload = true)
        }
        requestSmsPermissionButton.setOnClickListener {
            Haptics.tick(activity)
            onRequestReadSmsPermission()
        }
        ignoreSelectedButton.setOnClickListener { toggleIgnoreSelectedSms() }
        forwardSelectedButton.setOnClickListener {
            Haptics.tick(activity)
            forwardSelectedItems()
        }
        MotionUtils.attachPressSpring(selectAllTextButton, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(refreshHistoryButton, pressedScale = 0.92f)
        MotionUtils.attachPressSpring(smsSearchClearBtn, pressedScale = 0.94f)
        MotionUtils.attachPressSpring(requestSmsPermissionButton, pressedScale = 0.96f, hapticPress = true)
        MotionUtils.attachPressSpring(ignoreSelectedButton, pressedScale = 0.975f, hapticPress = true)
        MotionUtils.attachPressSpring(forwardSelectedButton, pressedScale = 0.975f, hapticPress = true)
    }

    fun updateKeyboardPadding(keyboardVisible: Boolean) {
        val density = activity.resources.displayMetrics.density
        val paddingBottom = ((if (keyboardVisible) 12 else 92) * density).toInt()
        forwardPillContainer.setPadding(
            forwardPillContainer.paddingLeft,
            forwardPillContainer.paddingTop,
            forwardPillContainer.paddingRight,
            paddingBottom,
        )
    }

    fun refresh(forceReload: Boolean = true) {
        val permissionChanged = hasReadSmsPermission() != lastLoadedWithSmsPermission
        if (!forceReload && hasLoadedHistory && !permissionChanged) {
            applyHistoryFilter()
            return
        }
        if ((forceReload || permissionChanged) && currentSearchQuery.isEmpty()) {
            smsLoadLimit = SMS_PAGE_SIZE
        }
        loadHistory(limit = smsLoadLimit, silent = false)
    }

    fun refreshIfLoaded() {
        if (hasLoadedHistory) {
            loadHistory(limit = smsLoadLimit, silent = true)
        }
    }

    fun refreshSilentlyIfLoaded() {
        if (hasLoadedHistory && !isLoadingHistory) {
            loadHistory(limit = smsLoadLimit, silent = true)
        }
    }

    fun onReadSmsPermissionResult(granted: Boolean) {
        if (granted) {
            loadHistory(limit = smsLoadLimit, silent = false)
        } else {
            applyHistoryFilter()
        }
    }

    private fun setHistoryFilter(filter: Int) {
        currentFilter = filter
        historyFilterSegmented.setSelectedIndex(filter, notify = false)
        applyHistoryFilter()
    }

    private fun applyHistoryFilter() {
        val hasSmsPerm = hasReadSmsPermission()
        val totalCount = allSmsItems.size
        val forwardedCount = allSmsItems.count { it.isForwarded }
        val unforwardedCount = allSmsItems.count { !it.isForwarded && !it.isIgnored }
        val notifCount = notificationItems.size

        historyFilterSegmented.setItemLabel(0, if (totalCount > 0) "全部($totalCount)" else "全部")
        historyFilterSegmented.setItemLabel(1, if (totalCount > 0) "未转发($unforwardedCount)" else "未转发")
        historyFilterSegmented.setItemLabel(2, if (totalCount > 0) "已转发($forwardedCount)" else "已转发")
        historyFilterSegmented.setItemLabel(3, if (notifCount > 0) "通知($notifCount)" else "通知")

        val baseList = when (currentFilter) {
            FILTER_UNFORWARDED -> allSmsItems.filter { !it.isForwarded && !it.isIgnored }
            FILTER_FORWARDED -> allSmsItems.filter { it.isForwarded }
            FILTER_NOTIFICATIONS -> notificationItems
            else -> allSmsItems
        }
        val query = currentSearchQuery.lowercase(Locale.getDefault())
        visibleItems = if (query.isEmpty()) {
            baseList
        } else {
            baseList.filter { item ->
                item.sender.lowercase(Locale.getDefault()).contains(query) ||
                    item.body.lowercase(Locale.getDefault()).contains(query) ||
                    item.appPackage.orEmpty().lowercase(Locale.getDefault()).contains(query)
            }
        }
        historyAdapter.updateItems(visibleItems)

        if (currentFilter == FILTER_NOTIFICATIONS) {
            requestSmsPermissionButton.visibility = View.GONE
            emptyStateLayout.visibility = if (visibleItems.isEmpty()) View.VISIBLE else View.GONE
            emptyStateText.text = when {
                query.isNotEmpty() && notificationItems.isNotEmpty() ->
                    "未找到匹配“$currentSearchQuery”的通知"
                else -> "暂无应用通知转发记录"
            }
        } else if (!hasSmsPerm) {
            emptyStateLayout.visibility = View.VISIBLE
            emptyStateText.text = activity.getString(R.string.sms_history_empty)
            requestSmsPermissionButton.visibility = View.VISIBLE
        } else {
            requestSmsPermissionButton.visibility = View.GONE
            emptyStateLayout.visibility = if (visibleItems.isEmpty()) View.VISIBLE else View.GONE
            emptyStateText.text = when {
                query.isNotEmpty() && allSmsItems.isNotEmpty() ->
                    "未找到匹配“$currentSearchQuery”的短信"
                allSmsItems.isNotEmpty() && currentFilter == FILTER_UNFORWARDED -> "暂无未转发短信"
                allSmsItems.isNotEmpty() && currentFilter == FILTER_FORWARDED -> "暂无已转发短信"
                else -> activity.getString(R.string.sms_history_empty)
            }
        }
    }

    private fun loadHistory(limit: Int = SMS_PAGE_SIZE, silent: Boolean = false) {
        if (isLoadingHistory) return
        isLoadingHistory = true
        if (!silent) {
            loadingProgress.visibility = View.VISIBLE
            emptyStateLayout.visibility = View.GONE
        }
        val hasSmsPerm = hasReadSmsPermission()
        val selectedSmsSnapshot = allSmsItems.filter { it.isSelected }.map { it.id }.toSet()
        val selectedNotifSnapshot = notificationItems.filter { it.isSelected }.map { it.id }.toSet()

        thread(name = "sms-history-loader") {
            val dao = SmsAgentDatabase.get(activity).smsMessageDao()

            // 1. Load forwarded app notification history from Room (independent of READ_SMS).
            val notifList = runCatching {
                dao.getBySource(SmsSource.NOTIFICATION, NOTIFICATION_PAGE_SIZE).map { entity ->
                    val syntheticId = -entity.id
                    SmsHistoryItem(
                        id = syntheticId,
                        sender = entity.sender,
                        body = entity.body,
                        timestamp = entity.receivedAtMillis,
                        isRead = true,
                        isSelected = syntheticId in selectedNotifSnapshot,
                        isForwarded = entity.status == SmsForwardStatus.SENT,
                        isIgnored = entity.status == SmsForwardStatus.SKIPPED,
                        forwardStatus = entity.status,
                        forwardError = entity.lastError,
                        isNotification = true,
                        appPackage = entity.appPackage,
                        dbRowId = entity.id,
                    )
                }
            }.getOrDefault(emptyList())

            // 2. Load current SMS inbox page + targeted batched Room lookup (avoids getAllMessages).
            val smsList = mutableListOf<SmsHistoryItem>()
            var hasMore = false
            if (hasSmsPerm) {
                data class RawInboxRow(
                    val id: Long,
                    val sender: String,
                    val body: String,
                    val timestamp: Long,
                    val isRead: Boolean,
                    val simSlot: Int?,
                    val hash: Int,
                )

                val rawRows = mutableListOf<RawInboxRow>()
                val uri = Uri.parse("content://sms/inbox")
                val baseProjection = arrayOf("_id", "address", "body", "date", "read")
                val subProjection = arrayOf(
                    "_id",
                    "address",
                    "body",
                    "date",
                    "read",
                    Telephony.Sms.SUBSCRIPTION_ID,
                )
                try {
                    val cursor = try {
                        activity.contentResolver.query(uri, subProjection, null, null, "date DESC")
                    } catch (_: IllegalArgumentException) {
                        activity.contentResolver.query(uri, baseProjection, null, null, "date DESC")
                    }
                    cursor?.use { c ->
                        val idCol = c.getColumnIndexOrThrow("_id")
                        val addressCol = c.getColumnIndexOrThrow("address")
                        val bodyCol = c.getColumnIndexOrThrow("body")
                        val dateCol = c.getColumnIndexOrThrow("date")
                        val readCol = c.getColumnIndexOrThrow("read")
                        val subCol = c.getColumnIndex(Telephony.Sms.SUBSCRIPTION_ID)

                        while (c.moveToNext()) {
                            if (rawRows.size >= limit) {
                                hasMore = true
                                break
                            }
                            val id = c.getLong(idCol)
                            val sender = c.getString(addressCol).orEmpty()
                            val body = c.getString(bodyCol).orEmpty()
                            val timestamp = c.getLong(dateCol)
                            val isRead = c.getInt(readCol) == 1
                            val subId = if (subCol >= 0 && !c.isNull(subCol)) c.getInt(subCol) else -1
                            val simSlot = SimSlotHelper.extractSimSlotFromSubId(subId)
                            val hash = (sender.ifBlank { "未知号码" } + body).hashCode()
                            rawRows.add(RawInboxRow(id, sender, body, timestamp, isRead, simSlot, hash))
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }

                val statusById = mutableMapOf<Long, Triple<String, String?, Long>>()
                val statusByHash = mutableMapOf<Int, Triple<String, String?, Long>>()
                if (rawRows.isNotEmpty()) {
                    runCatching {
                        rawRows.map { it.id }.distinct().chunked(SQLITE_BIND_CHUNK).forEach { chunk ->
                            dao.getBySystemSmsIds(chunk).forEach { msg ->
                                val id = msg.systemSmsId ?: return@forEach
                                val entry = Triple(msg.status, msg.lastError, msg.updatedAtMillis)
                                val prev = statusById[id]
                                if (prev == null || msg.updatedAtMillis >= prev.third) {
                                    statusById[id] = entry
                                }
                            }
                        }
                        rawRows.map { it.hash }.distinct().chunked(SQLITE_BIND_CHUNK).forEach { chunk ->
                            dao.getByMessageHashes(chunk).forEach { msg ->
                                val entry = Triple(msg.status, msg.lastError, msg.updatedAtMillis)
                                val prev = statusByHash[msg.messageHash]
                                if (prev == null || msg.updatedAtMillis >= prev.third) {
                                    statusByHash[msg.messageHash] = entry
                                }
                            }
                        }
                    }
                }
                val ignoredIds = AgentStateStore.getIgnoredSmsIds(activity)

                rawRows.forEach { row ->
                    val statusEntry = statusById[row.id] ?: statusByHash[row.hash]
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
                        row.id in ignoredIds -> {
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
                    smsList.add(
                        SmsHistoryItem(
                            id = row.id,
                            sender = row.sender,
                            body = row.body,
                            timestamp = row.timestamp,
                            isRead = row.isRead,
                            isSelected = row.id in selectedSmsSnapshot,
                            isForwarded = isForwarded,
                            isIgnored = isIgnored,
                            forwardStatus = forwardStatus,
                            forwardError = forwardError,
                            simSlot = row.simSlot,
                        ),
                    )
                }
            }

            activity.runOnUiThread {
                isLoadingHistory = false
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                loadingProgress.visibility = View.GONE
                hasLoadedHistory = true
                lastLoadedWithSmsPermission = hasSmsPerm
                hasMoreInboxSms = hasMore
                allSmsItems = smsList
                notificationItems = notifList
                applyHistoryFilter()
            }
        }
    }

    private fun updateForwardButtonState(selectedCount: Int) {
        if (selectedCount > 0) {
            val selectedItems = historyAdapter.getSelectedItems()
            val allSelectedIgnoredSms = selectedItems.isNotEmpty() &&
                selectedItems.all { !it.isNotification && it.isIgnored }
            when {
                currentFilter == FILTER_NOTIFICATIONS -> {
                    ignoreSelectedButton.visibility = View.GONE
                }
                currentFilter == FILTER_UNFORWARDED -> {
                    ignoreSelectedButton.visibility = View.VISIBLE
                    ignoreSelectedButton.text = activity.getString(
                        R.string.sms_history_ignore_selected,
                        selectedCount,
                    )
                }
                currentFilter == FILTER_ALL && allSelectedIgnoredSms -> {
                    ignoreSelectedButton.visibility = View.VISIBLE
                    ignoreSelectedButton.text = activity.getString(
                        R.string.sms_history_unignore_selected,
                        selectedCount,
                    )
                }
                else -> {
                    ignoreSelectedButton.visibility = View.GONE
                }
            }
            forwardSelectedButton.isEnabled = true
            forwardSelectedButton.text = activity.getString(
                R.string.sms_history_forward_selected,
                selectedCount,
            )
            forwardSelectedButton.setTextColor(activity.getColor(R.color.aurora_cta_text))
        } else {
            ignoreSelectedButton.visibility = View.GONE
            forwardSelectedButton.isEnabled = false
            forwardSelectedButton.text = activity.getString(
                when (currentFilter) {
                    FILTER_UNFORWARDED -> R.string.sms_history_action_none
                    FILTER_NOTIFICATIONS -> R.string.sms_history_forward_none_notification
                    else -> R.string.sms_history_forward_none
                },
            )
            forwardSelectedButton.setTextColor(activity.getColor(R.color.aurora_text_secondary))
        }

        isAllSelected = selectedCount > 0 && selectedCount == visibleItems.size
        selectAllTextButton.text = activity.getString(
            if (isAllSelected) R.string.sms_history_unselect_all else R.string.sms_history_select_all,
        )
    }

    private fun toggleIgnoreSelectedSms() {
        val selected = historyAdapter.getSelectedItems().filter { !it.isNotification }
        if (selected.isEmpty()) return

        val allSelectedIgnored = selected.all { it.isIgnored }
        if (!allSelectedIgnored && currentFilter != FILTER_UNFORWARDED) return
        if (allSelectedIgnored) {
            val ids = selected.map { it.id }
            val idSet = ids.toSet()
            historyAdapter.selectAll(false)
            thread(name = "sms-ignore-update") {
                runCatching {
                    AgentStateStore.removeIgnoredSmsIds(activity, ids)
                    val dao = SmsAgentDatabase.get(activity).smsMessageDao()
                    ids.forEach { id ->
                        dao.deleteBySystemSmsIdAndStatus(id, SmsForwardStatus.SKIPPED)
                    }
                }
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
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
                    onReloadAnalytics(false)
                    Haptics.tick(activity)
                    Toast.makeText(activity, "已取消忽略 ${ids.size} 条短信", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }

        val targets = selected.filter { !it.isForwarded && !it.isIgnored }
        if (targets.isEmpty()) {
            Haptics.tick(activity)
            Toast.makeText(activity, "所选短信均已转发，无需忽略", Toast.LENGTH_SHORT).show()
            historyAdapter.selectAll(false)
            return
        }

        val targetIds = targets.map { it.id }
        val targetIdSet = targetIds.toSet()
        thread(name = "sms-ignore-update") {
            runCatching {
                AgentStateStore.addIgnoredSmsIds(activity, targetIds)
                val dao = SmsAgentDatabase.get(activity).smsMessageDao()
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
                    activity,
                    "已忽略",
                    LogCodes.FORWARD_SKIPPED,
                    "已手动忽略 ${targetIds.size} 条历史短信转发",
                )
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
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
                onReloadAnalytics(false)
                Haptics.success(activity)
                Toast.makeText(activity, "已忽略 ${targetIds.size} 条短信转发", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun forwardSelectedItems() {
        val selected = historyAdapter.getSelectedItems()
        if (selected.isEmpty()) return

        val smsIdsToUnignore = selected.filter { !it.isNotification }.map { it.id }
        if (smsIdsToUnignore.isNotEmpty()) {
            AgentStateStore.removeIgnoredSmsIds(activity, smsIdsToUnignore)
        }

        val hasNotifications = selected.any { it.isNotification }
        val onItemDone: () -> Unit = {
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    onReloadAnalytics(false)
                    refreshSilentlyIfLoaded()
                }
            }
        }

        selected.forEach { item ->
            if (item.isNotification && item.dbRowId != null) {
                SmsDispatcher.retryStoredMessageById(activity, item.dbRowId, onItemDone)
            } else {
                val incomingSms = IncomingSms.fromRaw(
                    sender = item.sender,
                    body = item.body,
                    receivedAtMillis = item.timestamp,
                    systemSmsId = item.id,
                    simSlot = item.simSlot,
                )
                SmsDispatcher.dispatch(activity, incomingSms, SmsSource.MANUAL, onItemDone)
            }
        }

        Toast.makeText(
            activity,
            activity.getString(
                if (hasNotifications) {
                    R.string.sms_history_forward_trigger_toast_generic
                } else {
                    R.string.sms_history_forward_trigger_toast
                },
                selected.size,
            ),
            Toast.LENGTH_LONG,
        ).show()

        historyAdapter.selectAll(false)
    }

    private fun hasReadSmsPermission(): Boolean =
        activity.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    private companion object {
        private const val FILTER_ALL = 0
        private const val FILTER_UNFORWARDED = 1
        private const val FILTER_FORWARDED = 2
        private const val FILTER_NOTIFICATIONS = 3

        private const val SMS_PAGE_SIZE = 300
        private const val NOTIFICATION_PAGE_SIZE = 300
        private const val SQLITE_BIND_CHUNK = 500
        private const val MANUAL_IGNORE_REASON = "已手动忽略转发，不计入未转发数量"
    }
}
