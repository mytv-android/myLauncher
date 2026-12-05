package com.github.mytv.core.update

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class UpdateDownloader(
    private val updatesDir: File,
) {
    suspend fun download(
        manifest: UpdateManifest,
        onProgress: (Int) -> Unit,
    ): DownloadedApk = withContext(Dispatchers.IO) {
        updatesDir.mkdirs()
        val target = File(updatesDir, "myLauncher-${manifest.versionCode}.apk")
        val partial = File(updatesDir, "${target.name}.part")
        partial.delete()
        var connection: HttpURLConnection? = null
        try {
            connection = URL(manifest.url).openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = 8_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("Accept", "application/vnd.android.package-archive")
            val code = connection.responseCode
            if (code !in 200..299) throw UpdateNetworkException("HTTP $code")

            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            var lastPercent = -1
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
            DownloadedApk(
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
}
