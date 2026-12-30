package com.smsagent.network

import com.smsagent.sms.IncomingSms
import com.smsagent.sms.SmsTemplateFields
import com.smsagent.util.TimeFormatter
import com.smsagent.util.UrlEncoding
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object RemoteApiTemplateRenderer {

    fun render(template: String, sms: IncomingSms): String? {
        return render(
            template = template,
            title = sms.title,
            sender = sms.sender,
            body = sms.body,
            time = TimeFormatter.format(sms.receivedAtMillis),
            sim = sms.simLabel,
        )
    }

    fun render(
        template: String,
        title: String,
        sender: String,
        body: String,
        time: String,
        sim: String = "",
    ): String? {
        val trimmedTemplate = template.trim()
        if (trimmedTemplate.isBlank()) {
            return null
        }

        return if (SmsTemplateFields.allTokens.any { token -> trimmedTemplate.contains(token) }) {
            renderTemplateUrl(trimmedTemplate, title, sender, body, time, sim)
        } else {
            renderLegacyBarkUrl(trimmedTemplate, title, body)
        }
    }

    private fun renderTemplateUrl(
        template: String,
        title: String,
        sender: String,
        body: String,
        time: String,
        sim: String,
    ): String? {
        val rendered = template
            .replace(SmsTemplateFields.TOKEN_TITLE, encode(title))
            .replace(SmsTemplateFields.TOKEN_SENDER, encode(sender))
            .replace(SmsTemplateFields.TOKEN_TIME, encode(time))
            .replace(SmsTemplateFields.TOKEN_BODY, encode(body))
            .replace(SmsTemplateFields.TOKEN_SIM, encode(sim))

        return rendered.takeIf { it.toHttpUrlOrNull() != null }
    }

    private fun renderLegacyBarkUrl(baseApiUrl: String, title: String, body: String): String? {
        val baseUrl = baseApiUrl.trimEnd('/').toHttpUrlOrNull() ?: return null
        return baseUrl.newBuilder()
            .addPathSegment(title)
            .addPathSegment(body)
            .build()
            .toString()
    }

    private fun encode(value: String): String {
        return UrlEncoding.encode(value)
    }
}
