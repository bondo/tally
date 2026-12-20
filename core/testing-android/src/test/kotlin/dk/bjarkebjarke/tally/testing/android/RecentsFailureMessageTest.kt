package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// trace: M2-102.1
class RecentsFailureMessageTest {
    @Test
    fun showsTheScreenTheStepsRanOnBeforeTheScreenTheyEndedOn() {
        val message = recentsFailureMessage("pkg", listOf("card: did not work"), "tasks", "Overview", "Home")
        assertEquals(
            listOf(
                "pkg did not come back from Recents: card: did not work",
                "Recents tasks: tasks",
                "Before the steps: Overview",
                "The device showed: Home",
            ),
            message.lines(),
        )
    }

    @Test
    fun joinsSeveralFailuresWithSemicolons() {
        val message = recentsFailureMessage("pkg", listOf("a: did not work", "b: did not work"), "t", "x", "y")
        assertEquals("pkg did not come back from Recents: a: did not work; b: did not work", message.lines().first())
    }
}
