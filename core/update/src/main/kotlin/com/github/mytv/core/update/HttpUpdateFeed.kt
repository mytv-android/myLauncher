package com.github.mytv.core.update

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface UpdateFeed {
    suspend fun fetch(url: String): UpdateManifest
}

class HttpUpdateFeed : UpdateFeed {
    override suspend fun fetch(url: String): UpdateManifest = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = URL(url).openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = true
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Cache-Control", "no-cache")
            connection.setRequestProperty("User-Agent", "myLauncher-Android")
            val code = connection.responseCode
            if (code !in 200..299) throw UpdateNetworkException("HTTP $code")
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val text = StringBuilder()
                val buffer = CharArray(8 * 1024)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    text.append(buffer, 0, count)
                    if (text.length > 1024 * 1024) throw UpdateNetworkException("manifest too large")
                }
                text.toString()
            }
            UpdateManifestParser.parse(body)
        } finally {
            connection?.disconnect()
        }
    }
}

class UpdateNetworkException(message: String) : Exception(message)
