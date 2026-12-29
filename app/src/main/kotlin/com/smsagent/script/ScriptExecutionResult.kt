package com.smsagent.script

import com.smsagent.network.BarkForwardResult
import com.smsagent.state.LogCodes

data class ScriptHttpCallRecord(
    val method: String,
    val url: String,
    val status: Int,
    val ok: Boolean,
    val durationMillis: Long,
    val simulated: Boolean,
    val requestHeaders: Map<String, String> = emptyMap(),
    val requestBodyPreview: String? = null,
    val responseBodyPreview: String? = null,
    val error: String? = null,
    val errorCode: String? = null,
)

data class ScriptExecutionResult(
    val successful: Boolean,
    val skipped: Boolean,
    val message: String,
    val durationMillis: Long,
    val logs: List<String> = emptyList(),
    val httpCalls: List<ScriptHttpCallRecord> = emptyList(),
    val logCode: String = when {
        skipped -> LogCodes.FORWARD_SKIPPED
        successful -> LogCodes.FORWARD_SUCCESS
        else -> LogCodes.ERR_SCRIPT_UNKNOWN
    },
) {
    fun toForwardResult(): BarkForwardResult {
        return BarkForwardResult(
            successful = successful,
            message = message,
            durationMillis = durationMillis,
            skipped = skipped,
            logCode = logCode,
        )
    }
}
