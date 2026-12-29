package com.smsagent.util

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.smsagent.R

/**
 * 电池优化白名单与国产 ROM 自启动/省电策略跳转辅助工具。
 */
object BatteryOptimizationHelper {

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val powerManager = context.getSystemService(PowerManager::class.java) ?: return false
        return runCatching {
            powerManager.isIgnoringBatteryOptimizations(context.packageName)
        }.getOrDefault(false)
    }

    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(activity: Activity): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false

        val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${activity.packageName}")
        }
        if (tryStartActivity(activity, directIntent)) return true

        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        if (tryStartActivity(activity, listIntent)) return true

        return openAppDetails(activity)
    }

    fun hasDedicatedBatteryPolicyPage(): Boolean {
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
        return manufacturer.contains("xiaomi") ||
            manufacturer.contains("redmi") ||
            manufacturer.contains("poco") ||
            manufacturer.contains("oppo") ||
            manufacturer.contains("oneplus") ||
            manufacturer.contains("realme") ||
            manufacturer.contains("vivo") ||
            manufacturer.contains("iqoo") ||
            manufacturer.contains("huawei") ||
            manufacturer.contains("honor") ||
            manufacturer.contains("samsung")
    }

    fun openRomAutoStartSettings(activity: Activity): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false

        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
        val candidates = buildList {
            when {
                manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco") -> {
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.miui.securitycenter",
                                "com.miui.permcenter.autostart.AutoStartManagementActivity",
                            ),
                        ),
                    )
                    add(
                        Intent("miui.intent.action.OP_AUTO_START").apply {
                            addCategory(Intent.CATEGORY_DEFAULT)
                        },
                    )
                }
                manufacturer.contains("huawei") || manufacturer.contains("honor") -> {
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.hihonor.systemmanager",
                                "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                            ),
                        ),
                    )
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.huawei.systemmanager",
                                "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                            ),
                        ),
                    )
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.huawei.systemmanager",
                                "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
                            ),
                        ),
                    )
                }
                manufacturer.contains("oppo") || manufacturer.contains("oneplus") || manufacturer.contains("realme") -> {
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.oplus.safecenter",
                                "com.oplus.safecenter.permission.startup.StartupAppListActivity",
                            ),
                        ),
                    )
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.coloros.safecenter",
                                "com.coloros.safecenter.permission.startup.StartupAppListActivity",
                            ),
                        ),
                    )
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.oplus.battery",
                                "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity",
                            ),
                        ),
                    )
                }
                manufacturer.contains("vivo") || manufacturer.contains("iqoo") -> {
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.iqoo.secure",
                                "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
                            ),
                        ),
                    )
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.vivo.permissionmanager",
                                "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                            ),
                        ),
                    )
                }
                manufacturer.contains("samsung") -> {
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.samsung.android.sm_cn",
                                "com.samsung.android.sm.ui.ram.AutoRunActivity",
                            ),
                        ),
                    )
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.samsung.android.lool",
                                "com.samsung.android.sm.ui.battery.BatteryActivity",
                            ),
                        ),
                    )
                }
                manufacturer.contains("meizu") -> {
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.meizu.safe",
                                "com.meizu.safe.permission.SmartBGActivity",
                            ),
                        ),
                    )
                }
            }
        }

        for (intent in candidates) {
            if (tryStartActivity(activity, intent)) return true
        }
        return openAppDetails(activity)
    }

    fun openRomBatteryPolicySettings(activity: Activity): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false

        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
        val candidates = buildList {
            when {
                manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco") -> {
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.miui.powerkeeper",
                                "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
                            ),
                        ).apply {
                            putExtra("package_name", activity.packageName)
                            putExtra("package_label", activity.getString(R.string.app_name))
                        },
                    )
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.miui.powerkeeper",
                                "com.miui.powerkeeper.ui.HiddenAppsContainerManagementActivity",
                            ),
                        ),
                    )
                }
                manufacturer.contains("oppo") || manufacturer.contains("oneplus") || manufacturer.contains("realme") -> {
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.oplus.battery",
                                "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity",
                            ),
                        ),
                    )
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.coloros.oppoguardelf",
                                "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity",
                            ),
                        ),
                    )
                }
                manufacturer.contains("vivo") || manufacturer.contains("iqoo") -> {
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.vivo.abe",
                                "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity",
                            ),
                        ),
                    )
                }
                manufacturer.contains("huawei") || manufacturer.contains("honor") -> {
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.huawei.systemmanager",
                                "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                            ),
                        ),
                    )
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.hihonor.systemmanager",
                                "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                            ),
                        ),
                    )
                }
                manufacturer.contains("samsung") -> {
                    add(
                        Intent().setComponent(
                            ComponentName(
                                "com.samsung.android.lool",
                                "com.samsung.android.sm.battery.ui.BatteryActivity",
                            ),
                        ),
                    )
                }
            }
        }

        for (intent in candidates) {
            if (tryStartActivity(activity, intent)) return true
        }
        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        if (tryStartActivity(activity, listIntent)) return true
        return openAppDetails(activity)
    }

    private fun openAppDetails(activity: Activity): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:${activity.packageName}"))
        return tryStartActivity(activity, intent)
    }

    private fun tryStartActivity(activity: Activity, intent: Intent): Boolean {
        return runCatching {
            activity.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
