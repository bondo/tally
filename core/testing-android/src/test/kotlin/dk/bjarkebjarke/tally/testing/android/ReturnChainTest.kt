package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ReturnChainTest {
    private val ran = mutableListOf<String>()

    private fun step(
        name: String,
        works: Boolean,
    ) = ReturnStep(name) {
        ran += name
        works
    }

    @Test
    fun theFirstStepThatWorksWinsAndLaterStepsDoNotRun() {
        val outcome = returnByFirstStep(listOf(step("card", true), step("tap", true)))
        assertEquals("card", outcome.winner)
        assertEquals(emptyList<String>(), outcome.failures)
        assertEquals(listOf("card"), ran)
    }

    @Test
    fun aFailedStepIsFollowedByTheNextOne() {
        val outcome = returnByFirstStep(listOf(step("card", false), step("tap", true)))
        assertEquals("tap", outcome.winner)
        assertEquals(listOf("card: did not work"), outcome.failures)
    }

    @Test
    fun aStepThatThrowsCountsAsFailedAndSaysWhy() {
        val boom = ReturnStep("card") { error("stale") }
        val outcome = returnByFirstStep(listOf(boom, step("tap", true)))
        assertEquals("tap", outcome.winner)
        assertEquals(listOf("card: threw IllegalStateException: stale"), outcome.failures)
    }

    @Test
    fun noWinnerWhenEveryStepFailsAndEveryFailureIsListedInOrder() {
        val outcome = returnByFirstStep(listOf(step("card", false), step("tap", false)))
        assertNull(outcome.winner)
        assertEquals(listOf("card: did not work", "tap: did not work"), outcome.failures)
        assertEquals(listOf("card", "tap"), ran)
    }

    @Test
    fun noStepsIsNoWinner() {
        assertNull(returnByFirstStep(emptyList()).winner)
    }
}
