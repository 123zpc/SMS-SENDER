package com.smsagent.network

import android.os.SystemClock
import android.util.Log
import com.smsagent.sms.IncomingSms
import com.smsagent.sms.SmsForwardMetadata
import com.smsagent.state.ErrorTranslator
import com.smsagent.state.LogCodes
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

object BarkForwardClient {

    private const val TAG = "BarkForwardClient"

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()

    private val callbackExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sms-forward-callback").apply { isDaemon = false }
    }

    fun forwardSmsSync(
        remoteApiTemplate: String,
        sms: IncomingSms,
        metadata: SmsForwardMetadata,
    ): BarkForwardResult {
        val requestUrl = RemoteApiTemplateRenderer.render(remoteApiTemplate, sms)
        if (requestUrl == null) {
            val result = BarkForwardResult(
                successful = false,
                message = "转发地址格式不正确，请检查是否以 http:// 或 https:// 开头",
                durationMillis = 0L,
                logCode = LogCodes.ERR_INVALID_URL,
            )
            Log.w(TAG, metadata.logLine(result.message, result.durationMillis))
            return result
        }

        val request = Request.Builder()
            .url(requestUrl)
            .get()
            .build()
        val startedAtNanos = SystemClock.elapsedRealtimeNanos()

        return try {
            client.newCall(request).execute().use { response ->
                val duration = elapsedMillis(startedAtNanos)
                val result = if (response.isSuccessful) {
                    BarkForwardResult(
                        successful = true,
                        message = "接口返回 ${response.code}",
                        durationMillis = duration,
                        logCode = LogCodes.FORWARD_SUCCESS,
                    )
                } else {
                    val classified = ErrorTranslator.classifyHttpStatus(response.code)
                    BarkForwardResult(
                        successful = false,
                        message = classified.message,
                        durationMillis = duration,
                        logCode = classified.code,
                    )
                }

                if (response.isSuccessful) {
                    Log.i(TAG, "SMS Forward Success")
                    Log.i(TAG, metadata.logLine("HTTP ${response.code}", result.durationMillis))
                } else {
                    Log.w(TAG, metadata.logLine("HTTP ${response.code} ${response.message}", result.durationMillis))
                }

                result
            }
        } catch (throwable: Throwable) {
            val classified = ErrorTranslator.classifyNetworkError(throwable)
            val result = BarkForwardResult(
                successful = false,
                message = classified.message,
                durationMillis = elapsedMillis(startedAtNanos),
                logCode = classified.code,
            )
            Log.e(TAG, metadata.logLine(throwable.javaClass.name, result.durationMillis), throwable)
            result
        }
    }

    fun forwardSms(
        remoteApiTemplate: String,
        sms: IncomingSms,
        metadata: SmsForwardMetadata,
        onResult: (BarkForwardResult) -> Unit,
    ) {
        callbackExecutor.execute {
            onResult(forwardSmsSync(remoteApiTemplate, sms, metadata))
        }
    }

    private fun elapsedMillis(startedAtNanos: Long): Long {
        return TimeUnit.NANOSECONDS.toMillis(SystemClock.elapsedRealtimeNanos() - startedAtNanos)
    }
}
