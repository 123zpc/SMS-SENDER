package com.smsagent.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimePermissionPolicyTest {

    private val readSms = "android.permission.READ_SMS"
    private val receiveSms = "android.permission.RECEIVE_SMS"

    @Test
    fun autoRequestNeverOpensSettingsDirectly() {
        val result = RuntimePermissionPolicy.shouldOpenSettingsDirectly(
            missingPermissions = listOf(readSms, receiveSms),
            userInitiated = false,
            permanentlyDenied = setOf(readSms, receiveSms),
            shouldShowRationale = { false },
        )
        assertFalse(result)
    }

    @Test
    fun userInitiatedOpensSettingsWhenAllMissingArePermanentlyDenied() {
        val result = RuntimePermissionPolicy.shouldOpenSettingsDirectly(
            missingPermissions = listOf(readSms, receiveSms),
            userInitiated = true,
            permanentlyDenied = setOf(readSms, receiveSms),
            shouldShowRationale = { false },
        )
        assertTrue(result)
    }

    @Test
    fun userInitiatedStaysOnSystemDialogIfAnyPermissionStillShowsRationaleOrUnknown() {
        val rationaleResult = RuntimePermissionPolicy.shouldOpenSettingsDirectly(
            missingPermissions = listOf(readSms, receiveSms),
            userInitiated = true,
            permanentlyDenied = setOf(readSms, receiveSms),
            shouldShowRationale = { it == readSms },
        )
        assertFalse(rationaleResult)

        val unknownResult = RuntimePermissionPolicy.shouldOpenSettingsDirectly(
            missingPermissions = listOf(readSms, receiveSms),
            userInitiated = true,
            permanentlyDenied = setOf(readSms),
            shouldShowRationale = { false },
        )
        assertFalse(unknownResult)
    }

    @Test
    fun emptyMissingNeverOpensSettingsDirectly() {
        val result = RuntimePermissionPolicy.shouldOpenSettingsDirectly(
            missingPermissions = emptyList(),
            userInitiated = true,
            permanentlyDenied = setOf(readSms),
            shouldShowRationale = { false },
        )
        assertFalse(result)
    }

    @Test
    fun updatePermanentlyDeniedAddsHardDeniedAndRemovesGrantedOrRationale() {
        val updated = RuntimePermissionPolicy.updatePermanentlyDenied(
            current = setOf(readSms, receiveSms),
            permissions = listOf(readSms, receiveSms, "android.permission.POST_NOTIFICATIONS"),
            granted = listOf(true, false, false),
            shouldShowRationale = { it == receiveSms },
        )
        assertEquals(setOf("android.permission.POST_NOTIFICATIONS"), updated)
    }

    @Test
    fun evaluateDeniedResultHandlesSuppressedDialogSlowDenySoftDenyAndAuto() {
        assertEquals(
            RuntimePermissionPolicy.ResultAction.OPEN_SETTINGS_NOW,
            RuntimePermissionPolicy.evaluateDeniedResult(
                userInitiated = true,
                deniedPermissions = listOf(readSms),
                elapsedMs = RuntimePermissionPolicy.DIALOG_SUPPRESSED_THRESHOLD_MS - 1L,
                shouldShowRationaleAfter = { false },
            ),
        )
        assertEquals(
            RuntimePermissionPolicy.ResultAction.HINT_RETRY_FOR_SETTINGS,
            RuntimePermissionPolicy.evaluateDeniedResult(
                userInitiated = true,
                deniedPermissions = listOf(readSms),
                elapsedMs = RuntimePermissionPolicy.DIALOG_SUPPRESSED_THRESHOLD_MS,
                shouldShowRationaleAfter = { false },
            ),
        )
        assertEquals(
            RuntimePermissionPolicy.ResultAction.NONE,
            RuntimePermissionPolicy.evaluateDeniedResult(
                userInitiated = true,
                deniedPermissions = listOf(readSms),
                elapsedMs = 100L,
                shouldShowRationaleAfter = { true },
            ),
        )
        assertEquals(
            RuntimePermissionPolicy.ResultAction.NONE,
            RuntimePermissionPolicy.evaluateDeniedResult(
                userInitiated = false,
                deniedPermissions = listOf(readSms),
                elapsedMs = 100L,
                shouldShowRationaleAfter = { false },
            ),
        )
        assertEquals(
            RuntimePermissionPolicy.ResultAction.NONE,
            RuntimePermissionPolicy.evaluateDeniedResult(
                userInitiated = true,
                deniedPermissions = emptyList(),
                elapsedMs = 100L,
                shouldShowRationaleAfter = { false },
            ),
        )
    }

    @Test
    fun needsRestrictedSmsGuideMatchesAndroid15PlusSmsPermissionsOnly() {
        assertTrue(RuntimePermissionPolicy.needsRestrictedSmsGuide(35, listOf(readSms)))
        assertTrue(RuntimePermissionPolicy.needsRestrictedSmsGuide(36, listOf(receiveSms)))
        assertTrue(RuntimePermissionPolicy.needsRestrictedSmsGuide(37, listOf(readSms, receiveSms)))
        assertFalse(RuntimePermissionPolicy.needsRestrictedSmsGuide(34, listOf(readSms, receiveSms)))
        assertFalse(
            RuntimePermissionPolicy.needsRestrictedSmsGuide(
                37,
                listOf("android.permission.POST_NOTIFICATIONS"),
            ),
        )
    }

    @Test
    fun clearPermissionsRemovesOnlyTargetedEntries() {
        val notifications = "android.permission.POST_NOTIFICATIONS"
        val result = RuntimePermissionPolicy.clearPermissions(
            current = setOf(readSms, receiveSms, notifications),
            permissions = listOf(readSms, receiveSms),
        )
        assertEquals(setOf(notifications), result)
    }
}
