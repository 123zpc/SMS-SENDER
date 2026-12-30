package com.smsagent.state

import android.content.Context
import com.smsagent.util.TimeFormatter
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

object EventLogStore {

    private const val PREFS_NAME = "sms_agent_event_log"
    private const val KEY_EVENTS = "events"
    private const val KEY_EVENT_SEQUENCE = "event_sequence"
    private const val MAX_EVENTS = 300
    private const val SEPARATOR = "\n\n"
    private const val EXPORT_SEPARATOR = "\n\n============================================================\n\n"
    private val lock = Any()
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private var cachedEvents: MutableList<String>? = null
    private var cachedSequence: Long? = null

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        listeners.forEach { listener ->
            runCatching { listener() }
        }
    }

    fun append(context: Context, tag: String, code: String, message: String) {
        append(context, "$tag · $code", message)
    }

    fun append(context: Context, level: String, message: String) {
        synchronized(lock) {
            ensureLoaded(context)
            val sequence = (cachedSequence ?: 0L) + 1L
            cachedSequence = sequence
            val event = buildEvent(sequence, level, message)
            val events = cachedEvents!!
            events.add(0, event)
            if (events.size > MAX_EVENTS) {
                events.subList(MAX_EVENTS, events.size).clear()
            }

            prefs(context)
                .edit()
                .putLong(KEY_EVENT_SEQUENCE, sequence)
                .putString(KEY_EVENTS, events.joinToString(SEPARATOR))
                .apply()
        }
        notifyListeners()
    }

    fun getEventText(context: Context): String = synchronized(lock) {
        ensureLoaded(context)
        cachedEvents!!.joinToString(SEPARATOR)
    }

    fun getConsoleText(context: Context): String = synchronized(lock) {
        ensureLoaded(context)
        cachedEvents!!.asReversed().joinToString(SEPARATOR)
    }

    fun getExportText(context: Context): String {
        val events = synchronized(lock) {
            ensureLoaded(context)
            cachedEvents!!.asReversed().toList()
        }
        if (events.isEmpty()) {
            return ""
        }

        return buildString {
            appendLine("SMS SENDER 运行日志导出")
            appendLine("导出时间：${TimeFormatter.format(System.currentTimeMillis())}")
            appendLine("事件数量：${events.size}")
            append(EXPORT_SEPARATOR.trimStart())
            append(events.joinToString(EXPORT_SEPARATOR))
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            cachedEvents = mutableListOf()
            cachedSequence = 0L
            prefs(context).edit()
                .remove(KEY_EVENTS)
                .remove(KEY_EVENT_SEQUENCE)
                .apply()
        }
        notifyListeners()
    }

    private fun ensureLoaded(context: Context) {
        if (cachedEvents == null) {
            val sp = prefs(context)
            cachedSequence = sp.getLong(KEY_EVENT_SEQUENCE, 0L)
            cachedEvents = sp.getString(KEY_EVENTS, "").orEmpty()
                .split(SEPARATOR)
                .filter { it.isNotBlank() }
                .take(MAX_EVENTS)
                .toMutableList()
        }
    }

    private fun buildEvent(sequence: Long, level: String, message: String): String {
        val header = String.format(
            Locale.US,
            "#%05d %s [%s]",
            sequence,
            TimeFormatter.format(System.currentTimeMillis()),
            level,
        )
        val body = message
            .trimEnd()
            .ifBlank { "-" }
            .lines()
            .joinToString(separator = "\n") { line ->
                "  $line"
            }
        return "$header\n$body"
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
