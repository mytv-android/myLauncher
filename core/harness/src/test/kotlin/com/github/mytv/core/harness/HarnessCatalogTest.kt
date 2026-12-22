package com.github.mytv.core.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HarnessCatalogTest {
    @Test
    fun `five agents have unique skills and tool scopes`() {
        assertEquals(5, HarnessCatalog.agents.size)
        assertEquals(5, HarnessCatalog.agents.map { it.agent }.distinct().size)
        HarnessCatalog.agents.forEach { agent ->
            assertTrue(agent.skillIds.isNotEmpty())
            agent.skillIds.forEach { id -> assertTrue(HarnessCatalog.skill(id) != null) }
            agent.toolNames.forEach { name -> assertTrue(agent.agent in HarnessCatalog.tool(name)!!.agents) }
        }
    }

    @Test
    fun `dangerous generic execution primitives are absent`() {
        val forbidden = listOf("shell", "adb", "sql", "http.request", "intent", "install", "uninstall", "pin", "permission.grant")
        HarnessCatalog.tools.forEach { tool ->
            assertFalse(tool.name, forbidden.any { tool.name.equals(it, ignoreCase = true) })
        }
        assertFalse(HarnessCatalog.tool("settings.set")!!.parallelSafe)
        assertFalse(HarnessCatalog.tool("apps.organize")!!.parallelSafe)
        assertTrue(HarnessCatalog.tool("history.aggregate")!!.parallelSafe)
    }

    @Test
    fun `log tools are diagnostics read tools`() {
        listOf("logs.app", "logs.logcat").forEach { name ->
            val tool = HarnessCatalog.tool(name)!!
            assertEquals(ToolPermission.R1, tool.permission)
            assertTrue(HarnessAgent.DIAGNOSTICS in tool.agents)
            assertTrue(tool.parallelSafe)
        }
        val skill = HarnessCatalog.skill("diagnose.logs")!!
        assertEquals(listOf("logs.app", "logs.logcat"), skill.requiredTools)
        assertTrue(HarnessCatalog.agent(HarnessAgent.DIAGNOSTICS).toolNames.contains("logs.logcat"))
    }

    @Test
    fun `unknown enum ids use safe defaults`() {
        assertEquals(HarnessAgent.GENERAL, HarnessAgent.fromId("unknown"))
        assertEquals(ReasoningLevel.DEFAULT, ReasoningLevel.fromId(null))
        assertEquals(HarnessDialect.OPENAI_CHAT, HarnessDialect.fromId("unknown"))
    }
}
