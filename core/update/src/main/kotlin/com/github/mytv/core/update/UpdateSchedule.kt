package com.github.mytv.core.update

/** Startup checks are immediate; subsequent checks use success cadence or failure backoff. */
class UpdateSchedule {
    private var lastSuccessAt = 0L
    private var lastFailureAt = 0L
    private var failures = 0

    fun recordSuccess(nowMillis: Long) {
        lastSuccessAt = nowMillis
        lastFailureAt = 0L
        failures = 0
    }

    fun recordFailure(nowMillis: Long) {
        lastFailureAt = nowMillis
        failures = (failures + 1).coerceAtMost(FAILURE_DELAYS_MS.size)
    }

    fun isDue(nowMillis: Long, forceStartup: Boolean = false): Boolean =
        forceStartup || nowMillis >= nextAttemptAt()

    fun nextDelayMillis(nowMillis: Long): Long =
        (nextAttemptAt() - nowMillis).coerceAtLeast(0L)

    private fun nextAttemptAt(): Long = if (failures > 0) {
        lastFailureAt + FAILURE_DELAYS_MS[failures - 1]
    } else {
        lastSuccessAt + CHECK_INTERVAL_MS
    }

    companion object {
        const val CHECK_INTERVAL_MS = 3L * 60 * 60 * 1000
        val FAILURE_DELAYS_MS = longArrayOf(
            30_000L,
            2L * 60 * 1000,
            10L * 60 * 1000,
            30L * 60 * 1000,
        )
    }
}
