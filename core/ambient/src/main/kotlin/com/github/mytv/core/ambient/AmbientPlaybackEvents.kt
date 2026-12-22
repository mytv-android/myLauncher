package com.github.mytv.core.ambient

/** Real player callbacks for diagnostics hosts; implementations must not block the player thread. */
interface AmbientPlaybackEvents {
    fun sessionStarted(clip: AmbientClip, quality: AmbientQuality) {}
    fun event(
        type: String,
        code: String = "",
        positionMs: Long = 0,
        durationMs: Long = 0,
        details: Map<String, Any?> = emptyMap(),
    ) {}
    fun sessionFinished(positionMs: Long, durationMs: Long) {}
}
