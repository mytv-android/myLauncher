package com.github.mytv.core.harness

import java.net.URI
import java.util.Locale

object RequestPolicy {
    fun userAgent(versionName: String?, applicationName: String?): String {
        val version = sanitize(versionName).ifEmpty { "unknown" }
        val application = sanitize(applicationName).ifEmpty { "myLauncher" }
        return "myHarness/$version($application)"
    }

    private fun sanitize(value: String?): String = value.orEmpty()
        .filter { it == ' ' || it == '-' || it == '_' || it == '.' || it.isLetterOrDigit() }
        .trim()
        .take(80)

    fun normalizeBaseUrl(raw: String): String {
        val value = raw.trim().removeSuffix("/")
        val uri = URI(value)
        require(uri.scheme?.lowercase(Locale.ROOT) in setOf("http", "https")) { "SCHEME_REQUIRED" }
        require(!uri.host.isNullOrBlank()) { "HOST_REQUIRED" }
        require(uri.userInfo == null && uri.query == null && uri.fragment == null) { "URL_COMPONENT_NOT_ALLOWED" }
        require(uri.port in -1..65535) { "PORT_INVALID" }
        if (uri.scheme.equals("http", true)) require(isPrivateHost(uri.host)) { "PUBLIC_CLEARTEXT_NOT_ALLOWED" }
        return value
    }

    fun sameOrigin(first: String, second: String): Boolean {
        val a = URI(first)
        val b = URI(second)
        return a.scheme.equals(b.scheme, true) && a.host.equals(b.host, true) && effectivePort(a) == effectivePort(b)
    }

    fun isPrivateHost(host: String): Boolean {
        val normalized = host.trim('[', ']').lowercase(Locale.ROOT)
        if (normalized == "localhost" || normalized.endsWith(".localhost") || normalized.endsWith(".local")) return true
        if (normalized == "::1" || normalized.contains(':') &&
            (normalized.startsWith("fc") || normalized.startsWith("fd") || normalized.startsWith("fe80:"))
        ) return true
        val parts = normalized.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return false
        return parts[0] == 10 || parts[0] == 127 ||
            parts[0] == 169 && parts[1] == 254 ||
            parts[0] == 172 && parts[1] in 16..31 ||
            parts[0] == 192 && parts[1] == 168
    }

    private fun effectivePort(uri: URI): Int = when {
        uri.port >= 0 -> uri.port
        uri.scheme.equals("https", true) -> 443
        else -> 80
    }
}

class RunBudget(
    private val maxRounds: Int = 8,
    private val maxToolCalls: Int = 16,
    private val maxHandoffs: Int = 1,
) {
    var rounds: Int = 0
        private set
    var toolCalls: Int = 0
        private set
    var handoffs: Int = 0
        private set

    fun beginRound(): Boolean {
        if (rounds >= maxRounds) return false
        rounds++
        return true
    }

    fun beginToolCall(): Boolean {
        if (toolCalls >= maxToolCalls) return false
        toolCalls++
        return true
    }

    fun beginHandoff(): Boolean {
        if (handoffs >= maxHandoffs) return false
        handoffs++
        return true
    }
}
