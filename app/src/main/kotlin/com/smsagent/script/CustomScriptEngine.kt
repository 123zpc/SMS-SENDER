package com.smsagent.script

import com.smsagent.network.HttpClientProvider
import com.smsagent.network.RemoteApiTemplateRenderer
import com.smsagent.sms.IncomingSms
import com.smsagent.state.ErrorTranslator
import com.smsagent.state.LogCodes
import com.smsagent.util.TimeFormatter
import com.smsagent.util.UrlEncoding
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context as RhinoContext
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Function as RhinoFunction
import org.mozilla.javascript.NativeJSON
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.json.JsonParser

/**
 * Sandboxed JavaScript (ES6) execution engine backed by Mozilla Rhino 1.8.1 (interpreted mode).
 * Runs safely on any background thread with no WebView or UI dependency.
 */
object CustomScriptEngine {

    private const val SCRIPT_SOURCE_NAME = "custom-script.js"
    private const val MAX_JS_CPU_MILLIS = 5_000L
    private const val MAX_INSTRUCTIONS = 1_000_000L
    private const val INSTRUCTION_OBSERVER_THRESHOLD = 5_000
    private const val MAX_INTERPRETER_STACK_DEPTH = 128
    private const val MAX_HTTP_CALLS = 5
    private const val MAX_LOGS = 50
    private const val MAX_LOG_LENGTH = 500
    private const val MAX_RESPONSE_BODY_BYTES = 64 * 1024L
    private const val MAX_PREVIEW_LENGTH = 1_200
    private const val DEFAULT_TIMEOUT_MS = 8_000L
    private const val MIN_TIMEOUT_MS = 1_000L
    private const val MAX_TIMEOUT_MS = 15_000L

    private val ALLOWED_METHODS = setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")

    private val httpClient: OkHttpClient = HttpClientProvider.create(
        connectTimeoutSec = 5,
        readTimeoutSec = 8,
        writeTimeoutSec = 8,
        callTimeoutSec = 10,
    )

    private class ScriptTimeoutError(message: String) : Error(message)

    private class SandboxedContext(factory: ContextFactory) : RhinoContext(factory) {
        private var jsCpuUsedMillis: Long = 0L
        private var jsClockStartedAt: Long = nowMillis()
        private var jsClockPaused: Boolean = false
        var totalInstructions: Long = 0L
        var lastApiErrorCode: String? = null

        fun resetLimits() {
            jsCpuUsedMillis = 0L
            jsClockStartedAt = nowMillis()
            jsClockPaused = false
            totalInstructions = 0L
            lastApiErrorCode = null
        }

        fun pauseCpuClock() {
            if (!jsClockPaused) {
                jsCpuUsedMillis += (nowMillis() - jsClockStartedAt).coerceAtLeast(0L)
                jsClockPaused = true
            }
        }

        fun resumeCpuClock() {
            if (jsClockPaused) {
                jsClockStartedAt = nowMillis()
                jsClockPaused = false
            }
        }

        fun currentCpuMillis(): Long {
            return if (jsClockPaused) {
                jsCpuUsedMillis
            } else {
                jsCpuUsedMillis + (nowMillis() - jsClockStartedAt).coerceAtLeast(0L)
            }
        }
    }

    private fun throwApiError(cx: SandboxedContext, code: String, message: String): Nothing {
        cx.lastApiErrorCode = code
        throw RhinoContext.reportRuntimeError(message)
    }

    private val contextFactory = object : ContextFactory() {
        override fun makeContext(): RhinoContext = SandboxedContext(this)

        override fun observeInstructionCount(cx: RhinoContext, instructionCount: Int) {
            val sandboxed = cx as? SandboxedContext ?: return
            sandboxed.totalInstructions += instructionCount.toLong()
            if (sandboxed.totalInstructions > MAX_INSTRUCTIONS ||
                sandboxed.currentCpuMillis() > MAX_JS_CPU_MILLIS
            ) {
                throw ScriptTimeoutError("脚本运行超时或疑似死循环，已强制中止")
            }
        }
    }

    fun execute(
        script: String,
        sms: IncomingSms,
        source: String,
        configuredApiUrl: String,
        dryRun: Boolean = false,
    ): ScriptExecutionResult {
        val startedAtNanos = System.nanoTime()
        val trimmedScript = script.trim()
        if (trimmedScript.isEmpty()) {
            return ScriptExecutionResult(
                successful = false,
                skipped = false,
                message = "尚未编写自定义脚本",
                durationMillis = 0L,
                logCode = LogCodes.ERR_SCRIPT_EMPTY,
            )
        }

        val logs = mutableListOf<String>()
        val httpCalls = mutableListOf<ScriptHttpCallRecord>()

        val cx = contextFactory.enterContext() as SandboxedContext
        return try {
            cx.resetLimits()
            // Android 上 Rhino 必须使用解释模式，且必须在设置栈深度上限之前调用。
            cx.setInterpretedMode(true)
            cx.languageVersion = RhinoContext.VERSION_ES6
            cx.setMaximumInterpreterStackDepth(MAX_INTERPRETER_STACK_DEPTH)
            cx.setInstructionObserverThreshold(INSTRUCTION_OBSERVER_THRESHOLD)
            cx.wrapFactory.isJavaPrimitiveWrap = false
            cx.setClassShutter(ClassShutter { false })

            val scope: ScriptableObject = cx.initSafeStandardObjects()

            val smsObj = buildSmsObject(cx, scope, sms, source)
            val configObj = buildConfigObject(cx, scope, configuredApiUrl)
            val logFn = buildLogFunction(logs)
            val consoleObj = buildConsoleObject(cx, scope, logs)
            val utilsObj = buildUtilsObject(cx, scope)
            val httpObj = buildHttpObject(cx, scope, dryRun, httpCalls)
            val webhookObj = buildWebhookObject(cx, scope, sms, configuredApiUrl, dryRun, httpCalls)
            val ctxObj = buildCtxObject(cx, scope, smsObj, configObj, httpObj, webhookObj, utilsObj, logFn)

            ScriptableObject.putProperty(scope, "sms", smsObj)
            ScriptableObject.putProperty(scope, "config", configObj)
            ScriptableObject.putProperty(scope, "log", logFn)
            ScriptableObject.putProperty(scope, "console", consoleObj)
            ScriptableObject.putProperty(scope, "utils", utilsObj)
            ScriptableObject.putProperty(scope, "http", httpObj)
            ScriptableObject.putProperty(scope, "webhook", webhookObj)
            ScriptableObject.putProperty(scope, "ctx", ctxObj)

            val topLevelResult = cx.evaluateString(scope, script, SCRIPT_SOURCE_NAME, 1, null)

            val entryFn = findEntryFunction(scope, sms.isNotification)
            val returnValue = if (entryFn != null) {
                entryFn.call(cx, scope, scope, arrayOf(smsObj, ctxObj))
            } else {
                topLevelResult
            }

            interpretReturnValue(
                cx = cx,
                scope = scope,
                returnValue = returnValue,
                dryRun = dryRun,
                httpCalls = httpCalls,
                logs = logs,
                durationMillis = elapsedMillis(startedAtNanos),
            )
        } catch (timeout: ScriptTimeoutError) {
            ScriptExecutionResult(
                successful = false,
                skipped = false,
                message = timeout.message ?: "脚本运行超时或疑似死循环，已强制中止",
                durationMillis = elapsedMillis(startedAtNanos),
                logs = logs.toList(),
                httpCalls = httpCalls.toList(),
                logCode = LogCodes.ERR_SCRIPT_TIMEOUT,
            )
        } catch (_: StackOverflowError) {
            ScriptExecutionResult(
                successful = false,
                skipped = false,
                message = "脚本递归层级过深，已中止执行",
                durationMillis = elapsedMillis(startedAtNanos),
                logs = logs.toList(),
                httpCalls = httpCalls.toList(),
                logCode = LogCodes.ERR_SCRIPT_STACK_OVERFLOW,
            )
        } catch (rhinoEx: RhinoException) {
            val line = rhinoEx.lineNumber()
            val detail = rhinoEx.details().orEmpty().ifBlank { rhinoEx.message.orEmpty() }
            val message = if (line > 0) {
                "脚本第 $line 行运行出错：$detail"
            } else {
                "脚本运行出错：$detail"
            }
            ScriptExecutionResult(
                successful = false,
                skipped = false,
                message = message,
                durationMillis = elapsedMillis(startedAtNanos),
                logs = logs.toList(),
                httpCalls = httpCalls.toList(),
                logCode = cx.lastApiErrorCode ?: LogCodes.ERR_SCRIPT_RUNTIME,
            )
        } catch (_: Throwable) {
            ScriptExecutionResult(
                successful = false,
                skipped = false,
                message = "脚本运行发生未知错误",
                durationMillis = elapsedMillis(startedAtNanos),
                logs = logs.toList(),
                httpCalls = httpCalls.toList(),
                logCode = LogCodes.ERR_SCRIPT_UNKNOWN,
            )
        } finally {
            RhinoContext.exit()
        }
    }

    fun formatTestReport(result: ScriptExecutionResult): String {
        val sb = StringBuilder()
        val statusLabel = when {
            result.skipped -> "已忽略"
            result.successful -> "成功"
            else -> "失败"
        }
        sb.append("结果：").append(statusLabel)
            .append(" [").append(result.logCode).append("]")
            .append("（").append(result.durationMillis).append("ms）\n")
        sb.append("摘要：").append(result.message)

        if (result.httpCalls.isNotEmpty()) {
            sb.append("\n\n网络请求（").append(result.httpCalls.size).append("）")
            result.httpCalls.forEachIndexed { index, call ->
                sb.append("\n#").append(index + 1).append(" ")
                if (call.simulated) sb.append("[模拟] ")
                sb.append(call.method).append(" ").append(call.url)
                sb.append("\n状态：")
                if (call.error != null) {
                    val codeTag = call.errorCode?.let { " [$it]" }.orEmpty()
                    sb.append("失败").append(codeTag).append(" - ").append(call.error)
                } else {
                    sb.append("接口返回 ").append(call.status)
                        .append(if (call.ok) "（成功" else "（失败")
                        .append("，").append(call.durationMillis).append("ms）")
                }
                if (call.requestHeaders.isNotEmpty()) {
                    sb.append("\n请求头：")
                    call.requestHeaders.entries.joinTo(sb, separator = "; ") { "${it.key}: ${it.value}" }
                }
                if (!call.requestBodyPreview.isNullOrBlank()) {
                    sb.append("\n请求体：\n").append(call.requestBodyPreview)
                }
                if (!call.responseBodyPreview.isNullOrBlank()) {
                    sb.append("\n响应体：\n").append(call.responseBodyPreview)
                }
            }
        }

        if (result.logs.isNotEmpty()) {
            sb.append("\n\n脚本输出（").append(result.logs.size).append("）")
            result.logs.forEach { line ->
                sb.append("\n· ").append(line)
            }
        }

        return sb.toString()
    }

    private fun buildSmsObject(
        cx: RhinoContext,
        scope: Scriptable,
        sms: IncomingSms,
        source: String,
    ): Scriptable {
        return cx.newObject(scope).apply {
            ScriptableObject.putProperty(this, "type", sms.eventType)
            ScriptableObject.putProperty(this, "sender", sms.sender)
            ScriptableObject.putProperty(this, "body", sms.body)
            ScriptableObject.putProperty(this, "simSlot", sms.simSlot ?: 0)
            ScriptableObject.putProperty(this, "simLabel", sms.simLabel)
            ScriptableObject.putProperty(this, "appPackage", sms.appPackage.orEmpty())
            ScriptableObject.putProperty(this, "appName", sms.appName.orEmpty())
            ScriptableObject.putProperty(this, "timestamp", sms.receivedAtMillis.toDouble())
            ScriptableObject.putProperty(this, "time", TimeFormatter.format(sms.receivedAtMillis))
            ScriptableObject.putProperty(this, "source", source)
        }
    }

    private fun buildConfigObject(
        cx: RhinoContext,
        scope: Scriptable,
        configuredApiUrl: String,
    ): Scriptable {
        return cx.newObject(scope).apply {
            ScriptableObject.putProperty(this, "apiUrl", configuredApiUrl)
        }
    }

    private fun buildWebhookObject(
        cx: RhinoContext,
        scope: Scriptable,
        sms: IncomingSms,
        configuredApiUrl: String,
        dryRun: Boolean,
        httpCalls: MutableList<ScriptHttpCallRecord>,
    ): Scriptable {
        val defaultTime = TimeFormatter.format(sms.receivedAtMillis)

        fun renderUrl(sandboxed: SandboxedContext, overrides: Scriptable?): String {
            if (configuredApiUrl.isBlank()) {
                throwApiError(
                    sandboxed,
                    LogCodes.ERR_API_UNCONFIGURED,
                    "尚未配置 Webhook 模板地址，请先在配置页保存",
                )
            }
            val title = overrides?.let { readOptionalString(it, "title") } ?: sms.title
            val sender = overrides?.let { readOptionalString(it, "sender") } ?: sms.sender
            val body = overrides?.let { readOptionalString(it, "body") } ?: sms.body
            val time = overrides?.let { readOptionalString(it, "time") } ?: defaultTime
            val sim = overrides?.let { readOptionalString(it, "sim") } ?: sms.simLabel
            return RemoteApiTemplateRenderer.render(
                template = configuredApiUrl,
                title = title,
                sender = sender,
                body = body,
                time = time,
                sim = sim,
            ) ?: throwApiError(
                sandboxed,
                LogCodes.ERR_INVALID_URL,
                "Webhook 模板地址格式无效，请检查是否以 http:// 或 https:// 开头",
            )
        }

        return cx.newObject(scope).apply {
            ScriptableObject.putProperty(this, "template", configuredApiUrl)
            ScriptableObject.putProperty(this, "configured", configuredApiUrl.isNotBlank())
            ScriptableObject.putProperty(this, "render", object : BaseFunction() {
                override fun call(
                    callCx: RhinoContext,
                    callScope: Scriptable,
                    thisObj: Scriptable,
                    args: Array<out Any?>,
                ): Any {
                    val sandboxed = callCx as SandboxedContext
                    val overrides = args.firstOrNull() as? Scriptable
                    return renderUrl(sandboxed, overrides)
                }
            })
            ScriptableObject.putProperty(this, "send", object : BaseFunction() {
                override fun call(
                    callCx: RhinoContext,
                    callScope: Scriptable,
                    thisObj: Scriptable,
                    args: Array<out Any?>,
                ): Any {
                    val sandboxed = callCx as SandboxedContext
                    val overrides = args.firstOrNull() as? Scriptable
                    val renderedUrl = renderUrl(sandboxed, overrides)
                    val options = callCx.newObject(callScope).apply {
                        ScriptableObject.putProperty(this, "method", "GET")
                        ScriptableObject.putProperty(this, "url", renderedUrl)
                        overrides?.let { obj ->
                            readOptionalScriptable(obj, "headers")?.let { h ->
                                ScriptableObject.putProperty(this, "headers", h)
                            }
                            readOptionalNumber(obj, "timeoutMs")?.let { t ->
                                ScriptableObject.putProperty(this, "timeoutMs", t)
                            }
                        }
                    }
                    return executeHttpFromOptions(
                        cx = sandboxed,
                        scope = callScope,
                        options = options,
                        dryRun = dryRun,
                        httpCalls = httpCalls,
                    ).jsResponse
                }
            })
        }
    }

    private fun buildCtxObject(
        cx: RhinoContext,
        scope: Scriptable,
        smsObj: Scriptable,
        configObj: Scriptable,
        httpObj: Scriptable,
        webhookObj: Scriptable,
        utilsObj: Scriptable,
        logFn: BaseFunction,
    ): Scriptable {
        return cx.newObject(scope).apply {
            ScriptableObject.putProperty(this, "sms", smsObj)
            ScriptableObject.putProperty(this, "config", configObj)
            ScriptableObject.putProperty(this, "http", httpObj)
            ScriptableObject.putProperty(this, "webhook", webhookObj)
            ScriptableObject.putProperty(this, "utils", utilsObj)
            ScriptableObject.putProperty(this, "log", logFn)
        }
    }

    private fun buildLogFunction(logs: MutableList<String>, prefix: String = ""): BaseFunction {
        return object : BaseFunction() {
            override fun call(
                cx: RhinoContext,
                scope: Scriptable,
                thisObj: Scriptable,
                args: Array<out Any?>,
            ): Any? {
                if (logs.size < MAX_LOGS) {
                    val joined = args.joinToString(separator = " ") { arg ->
                        formatJsValue(cx, scope, arg)
                    }
                    val entry = (prefix + joined).take(MAX_LOG_LENGTH)
                    logs.add(entry)
                }
                return Undefined.instance
            }
        }
    }

    private fun buildConsoleObject(
        cx: RhinoContext,
        scope: Scriptable,
        logs: MutableList<String>,
    ): Scriptable {
        return cx.newObject(scope).apply {
            ScriptableObject.putProperty(this, "log", buildLogFunction(logs))
            ScriptableObject.putProperty(this, "info", buildLogFunction(logs, "[INFO] "))
            ScriptableObject.putProperty(this, "warn", buildLogFunction(logs, "[WARN] "))
            ScriptableObject.putProperty(this, "error", buildLogFunction(logs, "[ERROR] "))
        }
    }

    private fun buildUtilsObject(cx: RhinoContext, scope: Scriptable): Scriptable {
        return cx.newObject(scope).apply {
            ScriptableObject.putProperty(this, "urlEncode", jsFunc1 { raw ->
                UrlEncoding.encode(raw)
            })
            ScriptableObject.putProperty(this, "base64Encode", jsFunc1 { raw ->
                Base64.getEncoder().encodeToString(raw.toByteArray(StandardCharsets.UTF_8))
            })
            ScriptableObject.putProperty(this, "base64Decode", object : BaseFunction() {
                override fun call(
                    callCx: RhinoContext,
                    callScope: Scriptable,
                    thisObj: Scriptable,
                    args: Array<out Any?>,
                ): Any {
                    val raw = args.firstOrNull()?.takeUnless { Undefined.isUndefined(it) }
                        ?.let { RhinoContext.toString(it) }
                        .orEmpty()
                    return try {
                        val cleaned = raw.replace(Regex("\\s+"), "")
                        String(Base64.getDecoder().decode(cleaned), StandardCharsets.UTF_8)
                    } catch (e: IllegalArgumentException) {
                        throwApiError(
                            callCx as SandboxedContext,
                            LogCodes.ERR_SCRIPT_RUNTIME,
                            "Base64 解码失败：${e.message ?: "格式无效"}",
                        )
                    }
                }
            })
            ScriptableObject.putProperty(this, "hmacSha256Base64", jsFunc2 { secret, message ->
                val mac = computeHmacSha256(secret, message)
                Base64.getEncoder().encodeToString(mac)
            })
            ScriptableObject.putProperty(this, "hmacSha256Hex", jsFunc2 { secret, message ->
                bytesToHex(computeHmacSha256(secret, message))
            })
            ScriptableObject.putProperty(this, "sha256Hex", jsFunc1 { raw ->
                val digest = MessageDigest.getInstance("SHA-256")
                    .digest(raw.toByteArray(StandardCharsets.UTF_8))
                bytesToHex(digest)
            })
            ScriptableObject.putProperty(this, "md5Hex", jsFunc1 { raw ->
                val digest = MessageDigest.getInstance("MD5")
                    .digest(raw.toByteArray(StandardCharsets.UTF_8))
                bytesToHex(digest)
            })
        }
    }

    private fun buildHttpObject(
        cx: RhinoContext,
        scope: Scriptable,
        dryRun: Boolean,
        httpCalls: MutableList<ScriptHttpCallRecord>,
    ): Scriptable {
        return cx.newObject(scope).apply {
            ScriptableObject.putProperty(this, "request", object : BaseFunction() {
                override fun call(
                    callCx: RhinoContext,
                    callScope: Scriptable,
                    thisObj: Scriptable,
                    args: Array<out Any?>,
                ): Any {
                    val sandboxed = callCx as SandboxedContext
                    val options = args.firstOrNull() as? Scriptable
                        ?: throwApiError(sandboxed, LogCodes.ERR_SCRIPT_BAD_REQUEST, "发起网络请求需要传入配置对象")
                    val outcome = executeHttpFromOptions(
                        cx = sandboxed,
                        scope = callScope,
                        options = options,
                        dryRun = dryRun,
                        httpCalls = httpCalls,
                    )
                    return outcome.jsResponse
                }
            })

            ScriptableObject.putProperty(this, "get", object : BaseFunction() {
                override fun call(
                    callCx: RhinoContext,
                    callScope: Scriptable,
                    thisObj: Scriptable,
                    args: Array<out Any?>,
                ): Any {
                    val sandboxed = callCx as SandboxedContext
                    val url = requireUrlArg(sandboxed, args.getOrNull(0), "http.get")
                    val headers = args.getOrNull(1) as? Scriptable
                    val options = callCx.newObject(callScope).apply {
                        ScriptableObject.putProperty(this, "method", "GET")
                        ScriptableObject.putProperty(this, "url", url)
                        if (headers != null) ScriptableObject.putProperty(this, "headers", headers)
                    }
                    return executeHttpFromOptions(sandboxed, callScope, options, dryRun, httpCalls).jsResponse
                }
            })

            ScriptableObject.putProperty(this, "post", object : BaseFunction() {
                override fun call(
                    callCx: RhinoContext,
                    callScope: Scriptable,
                    thisObj: Scriptable,
                    args: Array<out Any?>,
                ): Any {
                    val sandboxed = callCx as SandboxedContext
                    val url = requireUrlArg(sandboxed, args.getOrNull(0), "http.post")
                    val bodyArg = args.getOrNull(1)
                    val headers = args.getOrNull(2) as? Scriptable
                    val options = callCx.newObject(callScope).apply {
                        ScriptableObject.putProperty(this, "method", "POST")
                        ScriptableObject.putProperty(this, "url", url)
                        if (bodyArg != null && !Undefined.isUndefined(bodyArg)) {
                            ScriptableObject.putProperty(this, "body", bodyArg)
                        }
                        if (headers != null) ScriptableObject.putProperty(this, "headers", headers)
                    }
                    return executeHttpFromOptions(sandboxed, callScope, options, dryRun, httpCalls).jsResponse
                }
            })

            ScriptableObject.putProperty(this, "put", object : BaseFunction() {
                override fun call(
                    callCx: RhinoContext,
                    callScope: Scriptable,
                    thisObj: Scriptable,
                    args: Array<out Any?>,
                ): Any {
                    val sandboxed = callCx as SandboxedContext
                    val url = requireUrlArg(sandboxed, args.getOrNull(0), "http.put")
                    val bodyArg = args.getOrNull(1)
                    val headers = args.getOrNull(2) as? Scriptable
                    val options = callCx.newObject(callScope).apply {
                        ScriptableObject.putProperty(this, "method", "PUT")
                        ScriptableObject.putProperty(this, "url", url)
                        if (bodyArg != null && !Undefined.isUndefined(bodyArg)) {
                            ScriptableObject.putProperty(this, "body", bodyArg)
                        }
                        if (headers != null) ScriptableObject.putProperty(this, "headers", headers)
                    }
                    return executeHttpFromOptions(sandboxed, callScope, options, dryRun, httpCalls).jsResponse
                }
            })

            ScriptableObject.putProperty(this, "delete", object : BaseFunction() {
                override fun call(
                    callCx: RhinoContext,
                    callScope: Scriptable,
                    thisObj: Scriptable,
                    args: Array<out Any?>,
                ): Any {
                    val sandboxed = callCx as SandboxedContext
                    val url = requireUrlArg(sandboxed, args.getOrNull(0), "http.delete")
                    val headers = args.getOrNull(1) as? Scriptable
                    val options = callCx.newObject(callScope).apply {
                        ScriptableObject.putProperty(this, "method", "DELETE")
                        ScriptableObject.putProperty(this, "url", url)
                        if (headers != null) ScriptableObject.putProperty(this, "headers", headers)
                    }
                    return executeHttpFromOptions(sandboxed, callScope, options, dryRun, httpCalls).jsResponse
                }
            })

            ScriptableObject.putProperty(this, "postForm", object : BaseFunction() {
                override fun call(
                    callCx: RhinoContext,
                    callScope: Scriptable,
                    thisObj: Scriptable,
                    args: Array<out Any?>,
                ): Any {
                    val sandboxed = callCx as SandboxedContext
                    val url = requireUrlArg(sandboxed, args.getOrNull(0), "http.postForm")
                    val formObj = args.getOrNull(1) as? Scriptable
                        ?: throwApiError(sandboxed, LogCodes.ERR_SCRIPT_BAD_REQUEST, "表单提交的第二个参数必须是对象")
                    val headers = args.getOrNull(2) as? Scriptable
                    val options = callCx.newObject(callScope).apply {
                        ScriptableObject.putProperty(this, "method", "POST")
                        ScriptableObject.putProperty(this, "url", url)
                        ScriptableObject.putProperty(this, "form", formObj)
                        if (headers != null) ScriptableObject.putProperty(this, "headers", headers)
                    }
                    return executeHttpFromOptions(sandboxed, callScope, options, dryRun, httpCalls).jsResponse
                }
            })
        }
    }

    private data class HttpExecutionOutcome(
        val record: ScriptHttpCallRecord,
        val jsResponse: Scriptable,
    )

    private fun executeHttpFromOptions(
        cx: SandboxedContext,
        scope: Scriptable,
        options: Scriptable,
        dryRun: Boolean,
        httpCalls: MutableList<ScriptHttpCallRecord>,
    ): HttpExecutionOutcome {
        if (httpCalls.size >= MAX_HTTP_CALLS) {
            throwApiError(cx, LogCodes.ERR_SCRIPT_HTTP_LIMIT, "单次执行最多允许发起 $MAX_HTTP_CALLS 次网络请求")
        }

        val rawUrl = readOptionalString(options, "url")?.trim().orEmpty()
        if (rawUrl.isBlank()) {
            throwApiError(cx, LogCodes.ERR_SCRIPT_BAD_REQUEST, "网络请求缺少地址（url）")
        }
        val parsedBaseUrl = rawUrl.toHttpUrlOrNull()
        if (parsedBaseUrl == null || (parsedBaseUrl.scheme != "http" && parsedBaseUrl.scheme != "https")) {
            throwApiError(cx, LogCodes.ERR_SCRIPT_BAD_REQUEST, "网络请求地址无效，仅支持 http:// 或 https://")
        }

        val queryObj = readOptionalScriptable(options, "query")
            ?: readOptionalScriptable(options, "params")
        val finalUrl = if (queryObj != null) {
            val builder = parsedBaseUrl.newBuilder()
            readStringMap(queryObj).forEach { (key, value) ->
                builder.addQueryParameter(key, value)
            }
            builder.build()
        } else {
            parsedBaseUrl
        }

        val method = readOptionalString(options, "method")
            ?.trim()
            ?.uppercase(Locale.US)
            ?.ifBlank { "GET" }
            ?: "GET"
        if (method !in ALLOWED_METHODS) {
            throwApiError(cx, LogCodes.ERR_SCRIPT_BAD_REQUEST, "不支持的请求方式：$method")
        }

        val headers = linkedMapOf<String, String>()
        readOptionalScriptable(options, "headers")?.let { headersObj ->
            headers.putAll(readStringMap(headersObj))
        }

        val explicitContentType = readOptionalString(options, "contentType")?.trim()?.takeIf { it.isNotEmpty() }
            ?: headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value?.trim()

        val jsonProp = getPresentProperty(options, "json")
        val formProp = readOptionalScriptable(options, "form")
        val bodyProp = getPresentProperty(options, "body")

        var requestBodyPreview: String? = null
        val requestBody: RequestBody? = when {
            method == "GET" || method == "HEAD" -> null
            jsonProp != null -> {
                val jsonText = stringifyToJson(cx, scope, jsonProp)
                val contentType = explicitContentType ?: "application/json; charset=utf-8"
                if (headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                    headers["Content-Type"] = contentType
                }
                requestBodyPreview = jsonText.take(MAX_PREVIEW_LENGTH)
                jsonText.toRequestBody(contentType.toMediaTypeOrNull())
            }
            formProp != null -> {
                val formMap = readStringMap(formProp)
                val formBuilder = FormBody.Builder(StandardCharsets.UTF_8)
                formMap.forEach { (k, v) -> formBuilder.add(k, v) }
                if (headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                    headers["Content-Type"] = "application/x-www-form-urlencoded; charset=utf-8"
                }
                requestBodyPreview = formMap.entries.joinToString("&") { "${it.key}=${it.value}" }
                    .take(MAX_PREVIEW_LENGTH)
                formBuilder.build()
            }
            bodyProp != null -> {
                val isStructured = bodyProp is Scriptable
                val bodyText = if (isStructured) {
                    stringifyToJson(cx, scope, bodyProp)
                } else {
                    RhinoContext.toString(bodyProp)
                }
                val contentType = explicitContentType
                    ?: if (isStructured) "application/json; charset=utf-8" else "text/plain; charset=utf-8"
                if (headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                    headers["Content-Type"] = contentType
                }
                requestBodyPreview = bodyText.take(MAX_PREVIEW_LENGTH)
                bodyText.toRequestBody(contentType.toMediaTypeOrNull())
            }
            method == "POST" || method == "PUT" || method == "PATCH" -> {
                "".toRequestBody(explicitContentType?.toMediaTypeOrNull())
            }
            else -> null
        }

        val timeoutMs = readOptionalNumber(options, "timeoutMs")
            ?.toLong()
            ?.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
            ?: DEFAULT_TIMEOUT_MS

        if (dryRun) {
            val mockBody = """{"mock":true}"""
            val record = ScriptHttpCallRecord(
                method = method,
                url = finalUrl.toString(),
                status = 200,
                ok = true,
                durationMillis = 0L,
                simulated = true,
                requestHeaders = headers.toMap(),
                requestBodyPreview = requestBodyPreview,
                responseBodyPreview = mockBody,
                error = null,
            )
            httpCalls.add(record)
            val jsResp = buildJsResponseObject(
                cx = cx,
                scope = scope,
                ok = true,
                status = 200,
                statusText = "MOCK OK",
                body = mockBody,
                responseHeaders = emptyMap(),
                error = "",
                durationMillis = 0L,
                simulated = true,
            )
            return HttpExecutionOutcome(record, jsResp)
        }

        val requestBuilder = Request.Builder().url(finalUrl)
        headers.forEach { (key, value) ->
            if (key.isNotBlank()) {
                runCatching { requestBuilder.header(key, value) }
            }
        }
        requestBuilder.method(method, requestBody)

        val callClient = if (timeoutMs == DEFAULT_TIMEOUT_MS) {
            httpClient
        } else {
            httpClient.newBuilder()
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build()
        }

        val reqStartedAt = System.nanoTime()
        cx.pauseCpuClock()
        return try {
            callClient.newCall(requestBuilder.build()).execute().use { response ->
                val respBody = readCappedBody(response)
                val respHeaders = linkedMapOf<String, String>()
                response.headers.names().forEach { name ->
                    respHeaders[name] = response.headers.values(name).joinToString(", ")
                }
                val duration = elapsedMillis(reqStartedAt)
                val statusError = if (response.isSuccessful) null else ErrorTranslator.classifyHttpStatus(response.code)
                val record = ScriptHttpCallRecord(
                    method = method,
                    url = finalUrl.toString(),
                    status = response.code,
                    ok = response.isSuccessful,
                    durationMillis = duration,
                    simulated = false,
                    requestHeaders = headers.toMap(),
                    requestBodyPreview = requestBodyPreview,
                    responseBodyPreview = respBody.take(MAX_PREVIEW_LENGTH),
                    error = statusError?.message,
                    errorCode = statusError?.code,
                )
                httpCalls.add(record)
                val jsResp = buildJsResponseObject(
                    cx = cx,
                    scope = scope,
                    ok = response.isSuccessful,
                    status = response.code,
                    statusText = response.message,
                    body = respBody,
                    responseHeaders = respHeaders,
                    error = statusError?.message.orEmpty(),
                    durationMillis = duration,
                    simulated = false,
                )
                HttpExecutionOutcome(record, jsResp)
            }
        } catch (throwable: Throwable) {
            val duration = elapsedMillis(reqStartedAt)
            val classified = ErrorTranslator.classifyNetworkError(throwable)
            val record = ScriptHttpCallRecord(
                method = method,
                url = finalUrl.toString(),
                status = 0,
                ok = false,
                durationMillis = duration,
                simulated = false,
                requestHeaders = headers.toMap(),
                requestBodyPreview = requestBodyPreview,
                responseBodyPreview = null,
                error = classified.message,
                errorCode = classified.code,
            )
            httpCalls.add(record)
            val jsResp = buildJsResponseObject(
                cx = cx,
                scope = scope,
                ok = false,
                status = 0,
                statusText = "",
                body = "",
                responseHeaders = emptyMap(),
                error = classified.message,
                durationMillis = duration,
                simulated = false,
            )
            HttpExecutionOutcome(record, jsResp)
        } finally {
            cx.resumeCpuClock()
        }
    }

    private fun buildJsResponseObject(
        cx: RhinoContext,
        scope: Scriptable,
        ok: Boolean,
        status: Int,
        statusText: String,
        body: String,
        responseHeaders: Map<String, String>,
        error: String,
        durationMillis: Long,
        simulated: Boolean,
    ): Scriptable {
        val headersObj = cx.newObject(scope).apply {
            responseHeaders.forEach { (k, v) ->
                ScriptableObject.putProperty(this, k, v)
                ScriptableObject.putProperty(this, k.lowercase(Locale.US), v)
            }
        }
        return cx.newObject(scope).apply {
            ScriptableObject.putProperty(this, "ok", ok)
            ScriptableObject.putProperty(this, "status", status)
            ScriptableObject.putProperty(this, "statusText", statusText)
            ScriptableObject.putProperty(this, "body", body)
            ScriptableObject.putProperty(this, "headers", headersObj)
            ScriptableObject.putProperty(this, "error", error)
            ScriptableObject.putProperty(this, "durationMs", durationMillis.toDouble())
            ScriptableObject.putProperty(this, "simulated", simulated)
            ScriptableObject.putProperty(this, "json", object : BaseFunction() {
                override fun call(
                    callCx: RhinoContext,
                    callScope: Scriptable,
                    thisObj: Scriptable,
                    args: Array<out Any?>,
                ): Any? {
                    if (body.isBlank()) return null
                    return try {
                        JsonParser(callCx, callScope).parseValue(body)
                    } catch (_: JsonParser.ParseException) {
                        null
                    }
                }
            })
        }
    }

    private fun findEntryFunction(scope: Scriptable, isNotification: Boolean): RhinoFunction? {
        val candidates = if (isNotification) {
            listOf("onNotification", "onSms", "onMessage", "handle", "main")
        } else {
            listOf("onSms", "onMessage", "handle", "main")
        }
        for (name in candidates) {
            val value = ScriptableObject.getProperty(scope, name)
            if (value is RhinoFunction) {
                return value
            }
        }
        return null
    }

    private fun interpretReturnValue(
        cx: SandboxedContext,
        scope: Scriptable,
        returnValue: Any?,
        dryRun: Boolean,
        httpCalls: MutableList<ScriptHttpCallRecord>,
        logs: List<String>,
        durationMillis: Long,
    ): ScriptExecutionResult {
        val lastCall = httpCalls.lastOrNull()
        val lastCallSummary = lastCall?.let { summarizeHttpCall(it) }

        return when {
            returnValue is Boolean -> {
                if (!returnValue) {
                    ScriptExecutionResult(
                        successful = false,
                        skipped = true,
                        message = "脚本忽略此短信",
                        durationMillis = durationMillis,
                        logs = logs,
                        httpCalls = httpCalls,
                        logCode = LogCodes.FORWARD_SKIPPED,
                    )
                } else {
                    ScriptExecutionResult(
                        successful = true,
                        skipped = false,
                        message = lastCallSummary ?: "脚本执行成功",
                        durationMillis = durationMillis,
                        logs = logs,
                        httpCalls = httpCalls,
                        logCode = LogCodes.FORWARD_SUCCESS,
                    )
                }
            }
            returnValue is Scriptable -> {
                val skipProp = getPresentProperty(returnValue, "skip")
                    ?: getPresentProperty(returnValue, "ignore")
                if (skipProp != null && RhinoContext.toBoolean(skipProp)) {
                    val reason = readOptionalString(returnValue, "reason")
                        ?: readOptionalString(returnValue, "message")
                        ?: "脚本忽略此短信"
                    return ScriptExecutionResult(
                        successful = false,
                        skipped = true,
                        message = reason,
                        durationMillis = durationMillis,
                        logs = logs,
                        httpCalls = httpCalls,
                        logCode = LogCodes.FORWARD_SKIPPED,
                    )
                }

                val urlProp = readOptionalString(returnValue, "url")?.trim().orEmpty()
                if (urlProp.isNotEmpty()) {
                    val outcome = executeHttpFromOptions(cx, scope, returnValue, dryRun, httpCalls)
                    return ScriptExecutionResult(
                        successful = outcome.record.ok,
                        skipped = false,
                        message = summarizeHttpCall(outcome.record),
                        durationMillis = durationMillis,
                        logs = logs,
                        httpCalls = httpCalls,
                        logCode = if (outcome.record.ok) {
                            LogCodes.FORWARD_SUCCESS
                        } else {
                            outcome.record.errorCode ?: LogCodes.ERR_NET_IO
                        },
                    )
                }

                val okProp = getPresentProperty(returnValue, "ok")
                    ?: getPresentProperty(returnValue, "success")
                if (okProp != null) {
                    val ok = RhinoContext.toBoolean(okProp)
                    val msg = readOptionalString(returnValue, "message")
                        ?: readOptionalString(returnValue, "error")
                        ?: lastCallSummary
                        ?: if (ok) "脚本执行成功" else "脚本返回失败"
                    val code = if (ok) {
                        LogCodes.FORWARD_SUCCESS
                    } else {
                        lastCall?.takeUnless { it.ok }?.errorCode ?: LogCodes.ERR_SCRIPT_RUNTIME
                    }
                    return ScriptExecutionResult(
                        successful = ok,
                        skipped = false,
                        message = msg,
                        durationMillis = durationMillis,
                        logs = logs,
                        httpCalls = httpCalls,
                        logCode = code,
                    )
                }

                if (lastCall != null) {
                    ScriptExecutionResult(
                        successful = lastCall.ok,
                        skipped = false,
                        message = summarizeHttpCall(lastCall),
                        durationMillis = durationMillis,
                        logs = logs,
                        httpCalls = httpCalls,
                        logCode = if (lastCall.ok) {
                            LogCodes.FORWARD_SUCCESS
                        } else {
                            lastCall.errorCode ?: LogCodes.ERR_NET_IO
                        },
                    )
                } else {
                    ScriptExecutionResult(
                        successful = false,
                        skipped = false,
                        message = "脚本返回格式不正确（缺少 url / ok / skip），且未发起网络请求",
                        durationMillis = durationMillis,
                        logs = logs,
                        httpCalls = httpCalls,
                        logCode = LogCodes.ERR_SCRIPT_BAD_RETURN,
                    )
                }
            }
            returnValue is CharSequence -> {
                val trimmed = returnValue.toString().trim()
                if (trimmed.startsWith("http://", ignoreCase = true) ||
                    trimmed.startsWith("https://", ignoreCase = true)
                ) {
                    val options = cx.newObject(scope).apply {
                        ScriptableObject.putProperty(this, "method", "GET")
                        ScriptableObject.putProperty(this, "url", trimmed)
                    }
                    val outcome = executeHttpFromOptions(cx, scope, options, dryRun, httpCalls)
                    ScriptExecutionResult(
                        successful = outcome.record.ok,
                        skipped = false,
                        message = summarizeHttpCall(outcome.record),
                        durationMillis = durationMillis,
                        logs = logs,
                        httpCalls = httpCalls,
                        logCode = if (outcome.record.ok) {
                            LogCodes.FORWARD_SUCCESS
                        } else {
                            outcome.record.errorCode ?: LogCodes.ERR_NET_IO
                        },
                    )
                } else {
                    if (lastCall != null) {
                        ScriptExecutionResult(
                            successful = lastCall.ok,
                            skipped = false,
                            message = trimmed.ifBlank { summarizeHttpCall(lastCall) },
                            durationMillis = durationMillis,
                            logs = logs,
                            httpCalls = httpCalls,
                            logCode = if (lastCall.ok) {
                                LogCodes.FORWARD_SUCCESS
                            } else {
                                lastCall.errorCode ?: LogCodes.ERR_NET_IO
                            },
                        )
                    } else {
                        ScriptExecutionResult(
                            successful = false,
                            skipped = false,
                            message = "脚本未发起任何网络请求，也未返回结果或忽略标记",
                            durationMillis = durationMillis,
                            logs = logs,
                            httpCalls = httpCalls,
                            logCode = LogCodes.ERR_SCRIPT_NO_ACTION,
                        )
                    }
                }
            }
            else -> {
                if (lastCall != null) {
                    ScriptExecutionResult(
                        successful = lastCall.ok,
                        skipped = false,
                        message = summarizeHttpCall(lastCall),
                        durationMillis = durationMillis,
                        logs = logs,
                        httpCalls = httpCalls,
                        logCode = if (lastCall.ok) {
                            LogCodes.FORWARD_SUCCESS
                        } else {
                            lastCall.errorCode ?: LogCodes.ERR_NET_IO
                        },
                    )
                } else {
                    ScriptExecutionResult(
                        successful = false,
                        skipped = false,
                        message = "脚本未发起任何网络请求，也未返回结果或忽略标记",
                        durationMillis = durationMillis,
                        logs = logs,
                        httpCalls = httpCalls,
                        logCode = LogCodes.ERR_SCRIPT_NO_ACTION,
                    )
                }
            }
        }
    }

    private fun summarizeHttpCall(record: ScriptHttpCallRecord): String {
        val prefix = if (record.simulated) "[模拟] " else ""
        return when {
            record.error != null -> "$prefix${record.error}"
            !record.ok -> "$prefix${ErrorTranslator.classifyHttpStatus(record.status).message}"
            else -> "${prefix}接口返回 ${record.status}"
        }
    }

    private fun readCappedBody(response: okhttp3.Response): String {
        return runCatching {
            val source = response.body.source()
            source.request(MAX_RESPONSE_BODY_BYTES + 1L)
            val buffer = source.buffer
            val truncated = buffer.size > MAX_RESPONSE_BODY_BYTES
            val size = minOf(buffer.size, MAX_RESPONSE_BODY_BYTES)
            val text = buffer.readString(size, StandardCharsets.UTF_8)
            if (truncated) "$text\n...(已截断)" else text
        }.getOrDefault("")
    }

    private fun requireUrlArg(cx: SandboxedContext, arg: Any?, caller: String): String {
        if (arg == null || Undefined.isUndefined(arg)) {
            throwApiError(cx, LogCodes.ERR_SCRIPT_BAD_REQUEST, "$caller 缺少请求地址（url）")
        }
        return RhinoContext.toString(arg).trim()
    }

    private fun getPresentProperty(obj: Scriptable, name: String): Any? {
        val value = ScriptableObject.getProperty(obj, name)
        return if (value == null || value === Scriptable.NOT_FOUND || Undefined.isUndefined(value)) {
            null
        } else {
            value
        }
    }

    private fun readOptionalString(obj: Scriptable, name: String): String? {
        val value = getPresentProperty(obj, name) ?: return null
        return RhinoContext.toString(value)
    }

    private fun readOptionalNumber(obj: Scriptable, name: String): Double? {
        val value = getPresentProperty(obj, name) ?: return null
        val number = RhinoContext.toNumber(value)
        return if (number.isNaN() || number.isInfinite()) null else number
    }

    private fun readOptionalScriptable(obj: Scriptable, name: String): Scriptable? {
        return getPresentProperty(obj, name) as? Scriptable
    }

    private fun readStringMap(obj: Scriptable): LinkedHashMap<String, String> {
        val result = linkedMapOf<String, String>()
        obj.ids.forEach { rawKey ->
            val key = rawKey.toString()
            val value = if (rawKey is Int) {
                ScriptableObject.getProperty(obj, rawKey)
            } else {
                ScriptableObject.getProperty(obj, key)
            }
            if (value != null && value !== Scriptable.NOT_FOUND && !Undefined.isUndefined(value)) {
                result[key] = RhinoContext.toString(value)
            }
        }
        return result
    }

    private fun stringifyToJson(cx: RhinoContext, scope: Scriptable, value: Any?): String {
        val stringified = NativeJSON.stringify(cx, scope, value, null, null)
        return if (stringified == null || Undefined.isUndefined(stringified)) {
            "null"
        } else {
            RhinoContext.toString(stringified)
        }
    }

    private fun formatJsValue(cx: RhinoContext, scope: Scriptable, value: Any?): String {
        return when {
            value == null -> "null"
            Undefined.isUndefined(value) -> "undefined"
            value is CharSequence -> value.toString()
            value is Scriptable -> runCatching {
                val json = NativeJSON.stringify(cx, scope, value, null, null)
                if (json == null || Undefined.isUndefined(json)) RhinoContext.toString(value) else RhinoContext.toString(json)
            }.getOrElse { RhinoContext.toString(value) }
            else -> RhinoContext.toString(value)
        }
    }

    private fun jsFunc1(block: (String) -> String): BaseFunction {
        return object : BaseFunction() {
            override fun call(
                cx: RhinoContext,
                scope: Scriptable,
                thisObj: Scriptable,
                args: Array<out Any?>,
            ): Any {
                val input = args.firstOrNull()?.takeUnless { Undefined.isUndefined(it) }
                    ?.let { RhinoContext.toString(it) }
                    .orEmpty()
                return block(input)
            }
        }
    }

    private fun jsFunc2(block: (String, String) -> String): BaseFunction {
        return object : BaseFunction() {
            override fun call(
                cx: RhinoContext,
                scope: Scriptable,
                thisObj: Scriptable,
                args: Array<out Any?>,
            ): Any {
                val a = args.getOrNull(0)?.takeUnless { Undefined.isUndefined(it) }
                    ?.let { RhinoContext.toString(it) }
                    .orEmpty()
                val b = args.getOrNull(1)?.takeUnless { Undefined.isUndefined(it) }
                    ?.let { RhinoContext.toString(it) }
                    .orEmpty()
                return block(a, b)
            }
        }
    }

    private fun computeHmacSha256(secret: String, message: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(message.toByteArray(StandardCharsets.UTF_8))
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        val hex = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }

    private fun nowMillis(): Long {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
    }

    private fun elapsedMillis(startedAtNanos: Long): Long {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos)
    }
}
