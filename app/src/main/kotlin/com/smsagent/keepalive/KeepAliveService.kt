package com.smsagent.keepalive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.smsagent.MainActivity
import com.smsagent.update.UpdatePreferences
import com.smsagent.R
import com.smsagent.observer.SmsObserver
import com.smsagent.state.ErrorTranslator
import com.smsagent.state.EventLogStore
import com.smsagent.state.LogCodes
import com.smsagent.util.BatteryOptimizationHelper
import com.smsagent.worker.KeepAliveWorker
import com.smsagent.worker.SmsRetryWorker
import kotlin.concurrent.thread

class KeepAliveService : Service() {

    private var smsObserver: SmsObserver? = null
    private var isForegroundActive: Boolean = false

    override fun onCreate() {
        super.onCreate()
        if (!startAsForeground()) {
            stopSelf()
            return
        }
        registerSmsObserverIfPossible()
        EventLogStore.append(this, "监听", LogCodes.SVC_STARTED, "后台短信监听服务已启动")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isForegroundActive && !startAsForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        registerSmsObserverIfPossible()
        KeepAliveWorker.schedule(applicationContext)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        EventLogStore.append(
            applicationContext,
            "监听",
            LogCodes.SVC_TASK_REMOVED,
            "应用被从后台划掉，已安排自动恢复监听",
        )
        KeepAliveWorker.schedule(applicationContext)
        KeepAliveWorker.scheduleImmediateRecovery(applicationContext, delaySeconds = 2L)
        thread(name = "sms-task-removed-retry") {
            SmsRetryWorker.enqueueIfPending(applicationContext)
        }
        start(applicationContext, quietIfRestricted = true)
        super.onTaskRemoved(rootIntent)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        isForegroundActive = false
        running = false
        EventLogStore.append(
            applicationContext,
            "监听",
            LogCodes.SVC_TIMEOUT,
            "后台监听达到系统时长上限，已交由定时巡检继续守护",
        )
        KeepAliveWorker.schedule(applicationContext)
        stopSelf(startId)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isForegroundActive = false
        running = false
        smsObserver?.close()
        smsObserver = null
        EventLogStore.append(this, "监听", LogCodes.SVC_STOPPED, "后台短信监听服务已停止")
        super.onDestroy()
    }

    private fun registerSmsObserverIfPossible() {
        if (smsObserver != null) {
            return
        }

        smsObserver = SmsObserver.register(this)
    }

    private fun startAsForeground(): Boolean {
        return try {
            createNotificationChannel()
            val notification = createNotification()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForegroundActive = true
            running = true
            true
        } catch (throwable: Throwable) {
            Log.e(TAG, "Enter foreground mode failed", throwable)
            EventLogStore.append(
                this,
                "失败",
                LogCodes.ERR_FOREGROUND_START,
                ErrorTranslator.explainForegroundServiceError(throwable),
            )
            false
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return
        }

        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.keep_alive_channel_name),
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun createNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }

        return builder
            .setSmallIcon(R.drawable.ic_stat_sms)
            // 白色小图标在 MIUI 的浅色通知底上会隐形（白底白字），给它一个品牌蓝底色，
            // 通知栏/锁屏上就是蓝底白飞机，看得见。
            .setColor(ContextCompat.getColor(this, R.color.aurora_accent))
            .setContentTitle(getString(R.string.keep_alive_notification_title))
            .setContentText(getString(R.string.keep_alive_notification_text))
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setPriority(Notification.PRIORITY_MIN)
            .build()
    }

    companion object {
        private const val TAG = "KeepAliveService"
        private const val CHANNEL_ID = "sms_agent_keep_alive"
        private const val NOTIFICATION_ID = 10001

        @Volatile
        private var running: Boolean = false

        @Volatile
        private var refreshing: Boolean = false

        fun isRunning(): Boolean = running

        fun isRefreshing(): Boolean = refreshing

        fun start(context: Context, quietIfRestricted: Boolean = false) {
            val appContext = context.applicationContext
            if (quietIfRestricted && running) {
                return
            }
            if (
                quietIfRestricted &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                !BatteryOptimizationHelper.isIgnoringBatteryOptimizations(appContext)
            ) {
                return
            }
            val intent = Intent(appContext, KeepAliveService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appContext.startForegroundService(intent)
                } else {
                    appContext.startService(intent)
                }
            } catch (throwable: Throwable) {
                Log.e(TAG, "Start keep alive service failed", throwable)
                EventLogStore.append(
                    appContext,
                    "失败",
                    LogCodes.ERR_FOREGROUND_START,
                    ErrorTranslator.explainForegroundServiceError(throwable),
                )
            }
        }

        /**
         * 强制刷新通知栏图标：先停掉保活服务（旧通知随之消失），500ms 后再启动
         * （用当前 APK 的图标重发通知）。比只重发一次更彻底——系统先把旧通知
         * 整个撤掉，再按新图标重新画。更新后通知栏图标没变时点一下。
         */
        fun refreshNotification(context: Context) {
            val appContext = context.applicationContext
            refreshing = true
            appContext.stopService(Intent(appContext, KeepAliveService::class.java))
            Handler(Looper.getMainLooper()).postDelayed({
                refreshing = false
                start(appContext)
            }, 500)
        }

        /**
         * 应用刚更新完（版本号变了）时调用：保活服务先停再启动，
         * 通知栏图标强制重新读一次新 APK 里的图标，不用手动点刷新、不用重启手机。
         * 返回 true 表示已处理（调用方不用再正常启动服务）。
         */
        fun refreshIfUpdated(context: Context): Boolean {
            val current = UpdatePreferences.currentVersionCode(context)
            val lastSeen = UpdatePreferences.getLastSeenVersionCode(context)
            UpdatePreferences.setLastSeenVersionCode(context, current)
            if (lastSeen == 0L || lastSeen == current) return false
            refreshNotification(context)
            return true
        }
    }
}
