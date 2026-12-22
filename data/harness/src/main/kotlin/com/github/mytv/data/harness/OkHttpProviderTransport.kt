package com.github.mytv.data.harness

import com.github.mytv.core.harness.HarnessDialect
import com.github.mytv.core.harness.NdjsonDecoder
import com.github.mytv.core.harness.ProviderEvent
import com.github.mytv.core.harness.ProviderStopReason
import com.github.mytv.core.harness.SseDecoder
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Response

interface ProviderTransport {
    suspend fun stream(
        request: ProviderRequest,
        dialect: HarnessDialect,
        secrets: Set<String>,
        onEvent: (ProviderEvent) -> Unit,
    )
}

class ProviderHttpException(
    val status: Int,
    message: String,
    val retryAfterMillis: Long? = null,
) : IOException(message) {
    val retryable: Boolean get() = status == 429 || status >= 500
}

class OkHttpProviderTransport(
    private val client: OkHttpClient = defaultClient(),
) : ProviderTransport {
    override suspend fun stream(
        request: ProviderRequest,
        dialect: HarnessDialect,
        secrets: Set<String>,
        onEvent: (ProviderEvent) -> Unit,
    ) = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(ProviderRequestFactory.okHttpRequest(request))
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                if (continuation.isCancelled) return
                continuation.resumeWithException(error)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    try {
                        if (response.code in 300..399) {
                            throw ProviderHttpException(response.code, "Provider redirects are disabled")
                        }
                        if (!response.isSuccessful) {
                            val raw = response.body?.source()?.readUtf8(16 * 1024).orEmpty()
                            val message = errorMessage(raw, response.message).redact(secrets)
                            val retryAfter = response.header("Retry-After")?.toLongOrNull()?.times(1000)
                            throw ProviderHttpException(response.code, "HTTP ${response.code}: $message", retryAfter)
                        }
                        val body = response.body ?: throw IOException("Empty provider response")
                        val parser = ProviderParsers.create(dialect)
                        var terminal = false
                        fun emit(events: List<ProviderEvent>) {
                            events.forEach { event ->
                                if (event is ProviderEvent.Finished) terminal = true
                                onEvent(event)
                            }
                        }
                        body.byteStream().use { input ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            if (dialect == HarnessDialect.OLLAMA_CHAT) {
                                val decoder = NdjsonDecoder()
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    if (count > 0) emit(decoder.accept(buffer.copyOf(count)).flatMap(parser::acceptNdjson))
                                }
                                emit(decoder.finish().flatMap(parser::acceptNdjson))
                            } else {
                                val decoder = SseDecoder()
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    if (count > 0) emit(decoder.accept(buffer.copyOf(count)).flatMap(parser::acceptSse))
                                }
                                emit(decoder.finish().flatMap(parser::acceptSse))
                            }
                        }
                        emit(parser.finish())
                        if (!terminal) onEvent(ProviderEvent.Finished(ProviderStopReason.UNKNOWN, "EOF"))
                        if (continuation.isActive) continuation.resume(Unit)
                    } catch (error: Throwable) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
            }
        })
    }

    private fun errorMessage(raw: String, fallback: String): String {
        if (raw.isBlank()) return fallback.ifBlank { "Provider request failed" }
        return try {
            val json = com.github.mytv.core.harness.JObject(raw)
            val error = json.optJSONObject("error")
            error?.optString("message")?.takeIf { it.isNotEmpty() } ?: json.optString("message").ifEmpty { raw.take(500) }
        } catch (_: Exception) {
            raw.take(500)
        }
    }

    private fun String.redact(secrets: Set<String>): String = secrets.fold(this) { value, secret ->
        if (secret.length >= 4) value.replace(secret, "[redacted]") else value
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.MINUTES)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }
}
