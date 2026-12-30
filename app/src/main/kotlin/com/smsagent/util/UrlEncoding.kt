package com.smsagent.util

import java.nio.charset.StandardCharsets

/**
 * Pure-JVM URL encoder matching android.net.Uri.encode(value) behavior so template
 * rendering and custom script helpers work identically in Android and JVM unit tests.
 */
object UrlEncoding {

    private val HEX_DIGITS = "0123456789ABCDEF".toCharArray()

    fun encode(value: String): String {
        if (value.isEmpty()) return ""
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        val out = StringBuilder(bytes.size + 8)
        for (rawByte in bytes) {
            val b = rawByte.toInt() and 0xFF
            if (isUnreserved(b)) {
                out.append(b.toChar())
            } else {
                out.append('%')
                out.append(HEX_DIGITS[b ushr 4])
                out.append(HEX_DIGITS[b and 0x0F])
            }
        }
        return out.toString()
    }

    private fun isUnreserved(b: Int): Boolean {
        return (b in 'a'.code..'z'.code) ||
            (b in 'A'.code..'Z'.code) ||
            (b in '0'.code..'9'.code) ||
            b == '_'.code ||
            b == '-'.code ||
            b == '!'.code ||
            b == '.'.code ||
            b == '~'.code ||
            b == '\''.code ||
            b == '('.code ||
            b == ')'.code ||
            b == '*'.code
    }
}
