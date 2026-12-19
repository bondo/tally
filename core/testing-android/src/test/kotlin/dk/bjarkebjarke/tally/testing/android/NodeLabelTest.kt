package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NodeLabelTest {
    @Test
    fun listsDescriptionsAndTextsInScreenOrder() {
        val nodes = listOf(NodeLabel("Tally", null), NodeLabel(null, "Select"), NodeLabel("Clear all", "Clear"))
        assertEquals("Tally; Select; Clear all; Clear", summarizeLabels(nodes, 200))
    }

    @Test
    fun leavesOutBlankAndRepeatedLabels() {
        val nodes =
            listOf(NodeLabel(null, null), NodeLabel("", " "), NodeLabel("Tally", "Tally"), NodeLabel("Tally", null))
        assertEquals("Tally", summarizeLabels(nodes, 200))
    }

    @Test
    fun saysSoWhenNothingIsLabelled() {
        assertEquals("no labelled nodes", summarizeLabels(listOf(NodeLabel(null, null)), 200))
        assertEquals("no labelled nodes", summarizeLabels(emptyList(), 200))
    }

    @Test
    fun cutsAtTheMaximumAndSaysItDid() {
        val summary = summarizeLabels(List(50) { NodeLabel("label-$it", null) }, 40)
        assertEquals(40, summary.length)
        assertTrue(summary.endsWith("…"))
    }

    @Test
    fun keepsAShortSummaryWhole() {
        assertEquals("a; b", summarizeLabels(listOf(NodeLabel("a", null), NodeLabel("b", null)), 4))
    }
}
