package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class TurnCostTrackerTest {
    private val usage = AICodingAgentUsage(input_tokens = 1_000, output_tokens = 1_000)

    @Test
    fun `unpriced model adds nothing`() {
        val tracker = TurnCostTracker()

        assertNull(tracker.add("totally-unknown-model", usage))
        assertNull(tracker.cost)
        assertEquals(0, tracker.requests)
        assertNull(tracker.take())
    }

    @Test
    fun `costs accumulate across requests of one turn`() {
        val tracker = TurnCostTracker()

        val first = tracker.add("claude-opus-5", usage)!!
        val second = tracker.add("claude-opus-5", usage)!!

        assertEquals(0, BigDecimal("0.03").compareTo(first))
        assertEquals(0, BigDecimal("0.06").compareTo(second))
        assertEquals(2, tracker.requests)
        assertEquals("claude-opus-5", tracker.model)
    }

    @Test
    fun `take returns a snapshot once and clears the cost`() {
        val tracker = TurnCostTracker()
        tracker.add("claude-opus-5", usage)

        val snapshot = tracker.take()!!

        assertEquals(1, snapshot.requests)
        assertEquals("claude-opus-5", snapshot.model)
        assertNull(tracker.take())
    }

    @Test
    fun `begin resets everything`() {
        val tracker = TurnCostTracker()
        tracker.add("claude-opus-5", usage)

        tracker.begin()

        assertNull(tracker.cost)
        assertEquals("", tracker.model)
        assertEquals(0, tracker.requests)
    }

    @Test
    fun `tooltip mentions the model only when known`() {
        assertTrue(TurnCostTracker.tooltip("m1", 2).contains("on m1, over 2 request(s)"))
        assertTrue(TurnCostTracker.tooltip("", 1).contains("reply, over 1 request(s)"))
    }

    @Test
    fun `label is prefixed with an approximation sign`() {
        assertTrue(TurnCostTracker.label(BigDecimal("0.03")).startsWith("\u2248 "))
    }
}
