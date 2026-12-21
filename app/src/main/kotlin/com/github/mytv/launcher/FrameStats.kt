package com.github.mytv.launcher

/**
 * 最近一段时间的帧时间（FrameMetrics TOTAL_DURATION，API 24+），供诊断报告给出 P50 / P90 / P99（v3 §14、§17）。
 * 环形缓冲，只保留最近 [CAPACITY] 帧。
 */
object FrameStats {
    private const val CAPACITY = 3600
    private val durations = LongArray(CAPACITY)
    private var count = 0
    private var next = 0

    @Synchronized
    fun record(durationNs: Long) {
        durations[next] = durationNs
        next = (next + 1) % CAPACITY
        if (count < CAPACITY) count++
    }

    /** P50、P90、P99（毫秒）；还没有样本时为 null。 */
    @Synchronized
    fun percentilesMs(): List<Double>? {
        if (count == 0) return null
        val sorted = durations.copyOf(count).apply { sort() }
        return listOf(50, 90, 99).map { p -> sorted[((count - 1) * p) / 100] / 1_000_000.0 }
    }
}
