package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test

// trace: M2-402
class ScreenSummaryTest {
    @Test
    fun noForegroundPackageIsToldOfAndNoLabelsAreRead() {
        val summary = summarizeScreen(null, { fail("read the labels of $it") }, 100)

        assertEquals("no foreground package (no accessibility root)", summary)
    }

    @Test
    fun theForegroundPackageAndItsLabelsAreListed() {
        val read = mutableListOf<String>()

        val summary =
            summarizeScreen(
                "a.launcher",
                {
                    read += it
                    listOf(NodeLabel("Home", null), NodeLabel(null, "Search"))
                },
                100,
            )

        assertEquals("a.launcher: Home; Search", summary)
        assertEquals(listOf("a.launcher"), read)
    }

    @Test
    fun aFailedReadOfTheLabelsIsToldOfAndNotThrown() {
        val summary = summarizeScreen("a.launcher", { error("the node is gone") }, 100)

        assertEquals("a.launcher: labels not read (IllegalStateException: the node is gone)", summary)
    }

    @Test
    fun labelsLongerThanTheMaximumAreCut() {
        val summary = summarizeScreen("a.launcher", { listOf(NodeLabel("Home screen", "Search the web")) }, 12)

        assertEquals("a.launcher: Home screen…", summary)
    }

    @Test
    fun aLongErrorOfAFailedReadIsCutAtTheMaximum() {
        val summary = summarizeScreen("a.launcher", { error("the node is gone") }, 30)

        assertEquals("a.launcher: labels not read (IllegalStateE", summary)
    }
}
