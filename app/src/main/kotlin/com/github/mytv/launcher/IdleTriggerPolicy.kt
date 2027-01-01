package com.github.mytv.launcher

internal const val DEFAULT_SAVER_IDLE_SECONDS = 600

internal fun parseSaverIdleSeconds(raw: String?): Int =
    raw?.toIntOrNull()?.coerceAtLeast(0) ?: DEFAULT_SAVER_IDLE_SECONDS

internal fun resolveIdleTrigger(
    hostResumed: Boolean,
    restored: Boolean,
    page: String,
    hasOverlay: Boolean,
    idleMode: String?,
    idleMs: Long,
    ambientIdleSeconds: Int,
    saverIdleSeconds: Int,
): String? {
    if (!hostResumed || !restored || page != "home" || hasOverlay || idleMode != null) return null
    if (ambientIdleSeconds > 0 && idleMs >= ambientIdleSeconds * 1000L) return "ambient"
    if (saverIdleSeconds > 0 && idleMs >= saverIdleSeconds * 1000L) return "saver"
    return null
}
