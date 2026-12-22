package com.github.mytv.data.harness

import com.github.mytv.core.harness.JsonException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ToolSchemaValidatorTest {
    @Test
    fun `valid arguments retain their types`() {
        val value = ToolSchemaValidator.validate("settings.set", "{\"key\":\"ambient.quality\",\"value\":\"1080p\",\"expectedVersion\":2}")
        assertEquals("ambient.quality", value.optString("key"))
        assertEquals(2, value.optInt("expectedVersion"))
    }

    @Test
    fun `unknown tools fields types and missing required values are rejected`() {
        assertThrows(JsonException::class.java) { ToolSchemaValidator.validate("shell.exec", "{}") }
        assertThrows(JsonException::class.java) { ToolSchemaValidator.validate("settings.set", "{}") }
        assertThrows(JsonException::class.java) {
            ToolSchemaValidator.validate("settings.set", "{\"key\":\"a\",\"value\":true,\"expectedVersion\":1,\"admin\":true}")
        }
        assertThrows(JsonException::class.java) {
            ToolSchemaValidator.validate("settings.set", "{\"key\":\"a\",\"value\":true,\"expectedVersion\":1.5}")
        }
        assertThrows(JsonException::class.java) { ToolSchemaValidator.validate("settings.search", "{broken") }
    }
}
