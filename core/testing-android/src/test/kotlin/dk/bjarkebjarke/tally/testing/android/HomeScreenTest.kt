package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** M2-102.1 (#1061): a "Tally" label on the launcher Home screen is not a Recents card. */
class HomeScreenTest {
    private fun labels(vararg l: String) = l.map { NodeLabel(it, null) }

    @Test
    fun theHomeScreenOfTheFailedRunIsHome() {
        // The screen of ui job 156209224568: Home, with the app as a predicted app and as an icon.
        val home = labels("Sun, Dec 20", "Home", "Phone", "Messages", "Predicted app: Tally", "Tally", "Chrome")
        assertTrue(showsHomeScreen(home))
    }

    @Test
    fun aPredictedAppAloneMakesItHome() {
        assertTrue(showsHomeScreen(labels("Predicted app: Tally", "Tally")))
    }

    @Test
    fun recentsWithTheCardIsNotHome() {
        assertFalse(showsHomeScreen(labels("Tally", "Select", "Clear all")))
    }

    @Test
    fun anEmptyScreenIsNotHome() {
        assertFalse(showsHomeScreen(emptyList()))
    }

    @Test
    fun textLabelsCountToo() {
        assertTrue(showsHomeScreen(listOf(NodeLabel(null, "Predicted app: Tally"))))
    }
}
