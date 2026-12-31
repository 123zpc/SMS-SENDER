package com.smsagent.util

/**
 * Pure-JVM decision policy for Android runtime permission requests.
 *
 * Handles permanent denial ("不再询问" / denied twice / revoked in Settings /
 * Android 13-15 sideloaded Restricted Settings) where [Activity.requestPermissions]
 * silently bounces back as DENIED without displaying any system dialog.
 */
object RuntimePermissionPolicy {

    const val DIALOG_SUPPRESSED_THRESHOLD_MS = 800L
    const val ANDROID_15_SDK_INT = 35

    private const val PERM_READ_SMS = "android.permission.READ_SMS"
    private const val PERM_RECEIVE_SMS = "android.permission.RECEIVE_SMS"

    enum class ResultAction {
        NONE,
        OPEN_SETTINGS_NOW,
        HINT_RETRY_FOR_SETTINGS,
    }

    fun needsRestrictedSmsGuide(
        sdkInt: Int,
        permissions: Collection<String>,
    ): Boolean {
        return sdkInt >= ANDROID_15_SDK_INT &&
            permissions.any { it == PERM_READ_SMS || it == PERM_RECEIVE_SMS }
    }

    fun clearPermissions(
        current: Set<String>,
        permissions: Collection<String>,
    ): Set<String> {
        return current - permissions.toSet()
    }

    fun shouldOpenSettingsDirectly(
        missingPermissions: List<String>,
        userInitiated: Boolean,
        permanentlyDenied: Set<String>,
        shouldShowRationale: (String) -> Boolean,
    ): Boolean {
        if (!userInitiated || missingPermissions.isEmpty()) return false
        return missingPermissions.all { it in permanentlyDenied && !shouldShowRationale(it) }
    }

    fun updatePermanentlyDenied(
        current: Set<String>,
        permissions: List<String>,
        granted: List<Boolean>,
        shouldShowRationale: (String) -> Boolean,
    ): Set<String> {
        val next = current.toMutableSet()
        permissions.forEachIndexed { index, permission ->
            val isGranted = granted.getOrNull(index) == true
            if (isGranted || shouldShowRationale(permission)) {
                next.remove(permission)
            } else {
                next.add(permission)
            }
        }
        return next
    }

    fun evaluateDeniedResult(
        userInitiated: Boolean,
        deniedPermissions: List<String>,
        elapsedMs: Long,
        shouldShowRationaleAfter: (String) -> Boolean,
    ): ResultAction {
        if (!userInitiated || deniedPermissions.isEmpty()) return ResultAction.NONE
        val allNoRationaleAfter = deniedPermissions.all { !shouldShowRationaleAfter(it) }
        if (!allNoRationaleAfter) return ResultAction.NONE
        return if (elapsedMs < DIALOG_SUPPRESSED_THRESHOLD_MS) {
            ResultAction.OPEN_SETTINGS_NOW
        } else {
            ResultAction.HINT_RETRY_FOR_SETTINGS
        }
    }
}
