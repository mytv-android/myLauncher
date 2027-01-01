package com.github.mytv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IdleTriggerPolicyTest {

    @Test
    fun `parseSaverIdleSeconds respects explicit zero and falls back to default when unset`() {
        assertEquals(DEFAULT_SAVER_IDLE_SECONDS, parseSaverIdleSeconds(null))
        assertEquals(DEFAULT_SAVER_IDLE_SECONDS, parseSaverIdleSeconds("invalid"))
        assertEquals(0, parseSaverIdleSeconds("0"))
        assertEquals(0, parseSaverIdleSeconds("-10"))
        assertEquals(300, parseSaverIdleSeconds("300"))
    }

    @Test
    fun `resolveIdleTrigger never fires when launcher is not in foreground`() {
        assertNull(
            resolveIdleTrigger(
                hostResumed = false,
                restored = true,
                page = "home",
                hasOverlay = false,
                idleMode = null,
                idleMs = 3_600_000L,
                ambientIdleSeconds = 30,
                saverIdleSeconds = 600,
            ),
        )
    }

    @Test
    fun `resolveIdleTrigger never fires when both ambient and saver are disabled`() {
        assertNull(
            resolveIdleTrigger(
                hostResumed = true,
                restored = true,
                page = "home",
                hasOverlay = false,
                idleMode = null,
                idleMs = 86_400_000L,
                ambientIdleSeconds = 0,
                saverIdleSeconds = 0,
            ),
        )
    }

    @Test
    fun `resolveIdleTrigger fires ambient or saver when enabled and foreground idle exceeds threshold`() {
        assertEquals(
            "ambient",
            resolveIdleTrigger(
                hostResumed = true,
                restored = true,
                page = "home",
                hasOverlay = false,
                idleMode = null,
                idleMs = 30_000L,
                ambientIdleSeconds = 30,
                saverIdleSeconds = 600,
            ),
        )
        assertEquals(
            "saver",
            resolveIdleTrigger(
                hostResumed = true,
                restored = true,
                page = "home",
                hasOverlay = false,
                idleMode = null,
                idleMs = 600_000L,
                ambientIdleSeconds = 0,
                saverIdleSeconds = 600,
            ),
        )
        assertNull(
            resolveIdleTrigger(
                hostResumed = true,
                restored = true,
                page = "settings",
                hasOverlay = false,
                idleMode = null,
                idleMs = 600_000L,
                ambientIdleSeconds = 0,
                saverIdleSeconds = 600,
            ),
        )
    }
}
