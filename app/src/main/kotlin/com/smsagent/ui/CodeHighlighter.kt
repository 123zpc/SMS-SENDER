package com.smsagent.ui

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.core.content.ContextCompat
import com.smsagent.R

/**
 * Lightweight single-pass JavaScript syntax highlighter for preset previews and API docs.
 * Uses theme-aware aurora_code_* colors so light and dark modes stay crisp.
 */
object CodeHighlighter {

    private val KEYWORDS = setOf(
        "function", "var", "let", "const", "if", "else", "return",
        "for", "while", "try", "catch", "finally", "throw", "new",
        "true", "false", "null", "undefined", "typeof", "in",
    )

    private val BUILTINS = setOf(
        "sms", "ctx", "webhook", "config", "http", "utils",
        "console", "log", "Date", "JSON", "RegExp", "Math", "String", "Number", "Array",
    )

    fun highlightJs(context: Context, code: String): CharSequence {
        val ssb = SpannableStringBuilder(code)
        val n = code.length
        val keywordColor = ContextCompat.getColor(context, R.color.aurora_code_keyword)
        val stringColor = ContextCompat.getColor(context, R.color.aurora_code_string)
        val commentColor = ContextCompat.getColor(context, R.color.aurora_code_comment)
        val builtinColor = ContextCompat.getColor(context, R.color.aurora_code_builtin)
        val numberColor = ContextCompat.getColor(context, R.color.aurora_code_number)

        var i = 0
        while (i < n) {
            val ch = code[i]

            // Single-line comment: // ...
            if (ch == '/' && i + 1 < n && code[i + 1] == '/') {
                val start = i
                i += 2
                while (i < n && code[i] != '\n') i++
                ssb.setSpan(ForegroundColorSpan(commentColor), start, i, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                continue
            }

            // Multi-line comment: /* ... */
            if (ch == '/' && i + 1 < n && code[i + 1] == '*') {
                val start = i
                i += 2
                while (i + 1 < n && !(code[i] == '*' && code[i + 1] == '/')) i++
                i = if (i + 1 < n) i + 2 else n
                ssb.setSpan(ForegroundColorSpan(commentColor), start, i, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                continue
            }

            // Strings: "...", '...', `...`
            if (ch == '"' || ch == '\'' || ch == '`') {
                val quote = ch
                val start = i
                i++
                while (i < n) {
                    val cur = code[i]
                    if (cur == '\\') {
                        i += 2
                        continue
                    }
                    if (cur == quote) {
                        i++
                        break
                    }
                    if (cur == '\n' && quote != '`') break
                    i++
                }
                ssb.setSpan(ForegroundColorSpan(stringColor), start, i.coerceAtMost(n), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                continue
            }

            // Numbers
            if (ch.isDigit() && (i == 0 || !isIdentChar(code[i - 1]))) {
                val start = i
                while (i < n && (code[i].isDigit() || code[i] == '.')) i++
                ssb.setSpan(ForegroundColorSpan(numberColor), start, i, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                continue
            }

            // Identifiers / keywords / builtins
            if (isIdentStart(ch)) {
                val start = i
                while (i < n && isIdentChar(code[i])) i++
                val word = code.substring(start, i)
                when {
                    word in KEYWORDS -> ssb.setSpan(
                        ForegroundColorSpan(keywordColor),
                        start,
                        i,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    word in BUILTINS -> ssb.setSpan(
                        ForegroundColorSpan(builtinColor),
                        start,
                        i,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                continue
            }

            i++
        }
        return ssb
    }

    private fun isIdentStart(c: Char): Boolean = c.isLetter() || c == '_' || c == '$'
    private fun isIdentChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '$'
}
