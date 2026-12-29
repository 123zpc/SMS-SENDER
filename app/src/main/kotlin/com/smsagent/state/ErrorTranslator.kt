package com.smsagent.state

import android.content.Intent
import com.smsagent.data.SmsForwardStatus
import com.smsagent.dispatcher.SmsSource
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Translates technical exceptions, HTTP codes, and internal enums into
 * plain Chinese descriptions paired with canonical [LogCodes].
 */
object ErrorTranslator {

    data class CodedMessage(
        val code: String,
        val message: String,
    )

    fun classifyNetworkError(throwable: Throwable): CodedMessage {
        var current: Throwable? = throwable
        var hops = 0
        while (current != null && hops < 4) {
            when (current) {
                is UnknownHostException -> {
                    return CodedMessage(
                        LogCodes.ERR_NET_DNS,
                        "无法解析服务器域名，请检查网络或地址拼写",
                    )
                }
                is SocketTimeoutException, is InterruptedIOException -> {
                    return CodedMessage(
                        LogCodes.ERR_NET_TIMEOUT,
                        "请求超时，目标服务器长时间未响应",
                    )
                }
                is ConnectException, is NoRouteToHostException, is PortUnreachableException -> {
                    return CodedMessage(
                        LogCodes.ERR_NET_CONNECT,
                        "无法连接到目标服务器，请检查地址或端口",
                    )
                }
                is SSLException -> {
                    return CodedMessage(
                        LogCodes.ERR_NET_SSL,
                        "安全连接（HTTPS）握手失败，请检查证书或手机时间",
                    )
                }
                is IOException -> {
                    return CodedMessage(
                        LogCodes.ERR_NET_IO,
                        "网络连接中断，请稍后重试",
                    )
                }
            }
            val next = current.cause
            if (next === current) break
            current = next
            hops += 1
        }
        return CodedMessage(
            LogCodes.ERR_NET_IO,
            "网络请求失败，请检查网络连接",
        )
    }

    fun classifyHttpStatus(statusCode: Int): CodedMessage {
        return when (statusCode) {
            401, 403 -> CodedMessage(
                LogCodes.ERR_HTTP_AUTH,
                "推送地址无效或鉴权失败（状态码 $statusCode）",
            )
            404 -> CodedMessage(
                LogCodes.ERR_HTTP_NOT_FOUND,
                "推送接口不存在（状态码 404）",
            )
            429 -> CodedMessage(
                LogCodes.ERR_HTTP_RATE_LIMIT,
                "请求过于频繁，已被接口限流（状态码 429）",
            )
            in 400..499 -> CodedMessage(
                LogCodes.ERR_HTTP_CLIENT,
                "推送接口拒绝了请求（状态码 $statusCode）",
            )
            in 500..599 -> CodedMessage(
                LogCodes.ERR_HTTP_SERVER,
                "目标服务器内部异常（状态码 $statusCode）",
            )
            else -> CodedMessage(
                LogCodes.ERR_HTTP_CLIENT,
                "接口返回异常状态（状态码 $statusCode）",
            )
        }
    }

    fun explainForegroundServiceError(throwable: Throwable): String {
        val name = throwable.javaClass.simpleName
        return if (name.contains("ForegroundServiceStartNotAllowed") || throwable is SecurityException) {
            "系统限制了后台启动监听服务，请允许自启动并关闭省电优化"
        } else {
            "启动后台监听服务失败，请检查通知权限与省电策略"
        }
    }

    fun sourceLabel(source: String): String {
        return when (source) {
            SmsSource.BROADCAST -> "短信到达"
            SmsSource.CONTENT_OBSERVER -> "收件箱监控"
            SmsSource.RETRY_WORKER -> "网络恢复补发"
            SmsSource.MANUAL -> "手动转发"
            SmsSource.NOTIFICATION -> "通知监听"
            else -> "短信接收"
        }
    }

    fun statusLabel(status: String): String {
        return when (status) {
            SmsForwardStatus.SENT -> "已发送"
            SmsForwardStatus.SKIPPED -> "已忽略"
            SmsForwardStatus.FAILED -> "发送失败"
            SmsForwardStatus.PENDING -> "待发送"
            else -> status
        }
    }

    fun bootActionLabel(action: String): String {
        return if (action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            "应用版本已更新"
        } else {
            "手机开机完成"
        }
    }
}
