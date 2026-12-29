package com.smsagent.network

import com.smsagent.state.LogCodes

data class BarkForwardResult(
    val successful: Boolean,
    val message: String,
    val durationMillis: Long,
    val skipped: Boolean = false,
    val logCode: String = defaultCode(successful, skipped),
) {
    fun displayText(): String {
        return when {
            skipped -> "已忽略：$message，耗时 ${durationMillis}ms"
            successful -> "成功：$message，耗时 ${durationMillis}ms"
            else -> "失败 [$logCode]：$message，耗时 ${durationMillis}ms"
        }
    }

    private companion object {
        fun defaultCode(successful: Boolean, skipped: Boolean): String = when {
            skipped -> LogCodes.FORWARD_SKIPPED
            successful -> LogCodes.FORWARD_SUCCESS
            else -> LogCodes.ERR_DISPATCH
        }
    }
}
