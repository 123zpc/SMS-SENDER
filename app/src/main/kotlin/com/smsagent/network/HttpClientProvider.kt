package com.smsagent.network

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * Shared OkHttpClient factory so all callers reuse a single connection pool and dispatcher.
 */
object HttpClientProvider {

    private val baseClient: OkHttpClient = OkHttpClient()

    fun create(
        connectTimeoutSec: Long = 5,
        readTimeoutSec: Long = 8,
        writeTimeoutSec: Long = 8,
        callTimeoutSec: Long = 10,
        followRedirects: Boolean = true,
    ): OkHttpClient {
        return baseClient.newBuilder()
            .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .writeTimeout(writeTimeoutSec, TimeUnit.SECONDS)
            .callTimeout(if (callTimeoutSec <= 0L) 0L else callTimeoutSec, TimeUnit.SECONDS)
            .followRedirects(followRedirects)
            .followSslRedirects(followRedirects)
            .build()
    }
}
