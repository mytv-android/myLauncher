package com.github.mytv.core.update

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class UpdateDownloader(
    private val updatesDir: File,
) {
    suspend fun download(
        manifest: UpdateManifest,
        urls: List<String> = listOf(manifest.url),
        onProgress: (Int) -> Unit,
    ): DownloadedApk = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        for (url in urls.ifEmpty { listOf(manifest.url) }) {
            onProgress(0)
            try {
                return@withContext downloadFrom(url, manifest, onProgress)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                lastError = error
            }
        }
        throw lastError ?: UpdateNetworkException("no route")
    }

    /** A route that cannot move [SPEED_GATE_BYTES] within [SPEED_GATE_MS] is dropped for the next one. */
    private fun downloadFrom(
        url: String,
        manifest: UpdateManifest,
        onProgress: (Int) -> Unit,
    ): DownloadedApk {
        updatesDir.mkdirs()
        val target = File(updatesDir, "myLauncher-${manifest.versionCode}.apk")
        val partial = File(updatesDir, "${target.name}.part")
        partial.delete()
        var connection: HttpURLConnection? = null
        try {
            connection = URL(url).openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = true
            connection.connectTimeout = 8_000
            connection.readTimeout = SPEED_GATE_MS.toInt()
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/vnd.android.package-archive")
            connection.setRequestProperty("User-Agent", USER_AGENT)
            val code = connection.responseCode
            if (code !in 200..299) throw UpdateNetworkException("HTTP $code")

            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            var lastPercent = -1
            val gateBytes = minOf(SPEED_GATE_BYTES, manifest.size)
            val gateDeadline = System.currentTimeMillis() + SPEED_GATE_MS
            connection.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > manifest.size) throw UpdateNetworkException("size exceeded")
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        if (total < gateBytes && System.currentTimeMillis() > gateDeadline) {
                            throw UpdateNetworkException("below speed gate")
                        }
                        val percent = ((total * 100) / manifest.size).toInt().coerceIn(0, 99)
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent)
                        }
                    }
                }
            }
            if (total != manifest.size) throw UpdateNetworkException("size mismatch")
            if (!partial.renameTo(target)) {
                target.delete()
                if (!partial.renameTo(target)) throw UpdateNetworkException("rename failed")
            }
            onProgress(100)
            return DownloadedApk(
                file = target,
                size = total,
                sha256 = digest.digest().toHex(),
            )
        } catch (error: Throwable) {
            partial.delete()
            throw error
        } finally {
            connection?.disconnect()
        }
    }

    private fun ByteArray.toHex(): String {
        val builder = StringBuilder(size * 2)
        for (byte in this) builder.append("%02x".format(byte.toInt() and 0xff))
        return builder.toString()
    }

    private companion object {
        const val SPEED_GATE_MS = 5_000L
        const val SPEED_GATE_BYTES = 1L shl 20
        const val USER_AGENT = "myLauncher-Android"
    }
}
