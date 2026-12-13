package com.github.piotrszybicki.independentintelijaiplugin.agents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentHandoffTest {
    @Test
    fun `a new handoff is a draft and not settled`() {
        val handoff = AgentHandoff("agent", "spec.md", "parent")

        assertEquals(AgentHandoff.DRAFT, handoff.state)
        assertFalse(handoff.isSettled)
    }

    @Test
    fun `every non draft state is settled`() {
        listOf(AgentHandoff.PROCEEDED, AgentHandoff.CANCELLED, AgentHandoff.FAILED).forEach { state ->
            assertTrue(state, AgentHandoff("a", "s", "p", state = state).isSettled)
        }
    }
}
