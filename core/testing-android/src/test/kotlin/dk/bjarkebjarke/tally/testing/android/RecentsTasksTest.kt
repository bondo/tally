package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RecentsTasksTest {
    private val pkg = "dk.bjarkebjarke.tally"

    @Test
    fun keepsTheLinesThatNameThePackageTrimmedAndJoined() {
        val dump =
            "Recent tasks:\n  * Recent #0: Task{1 #5 A=$pkg U=0}\n  * Recent #1: Task{2 #6 A=other}\n" +
                "    realActivity=$pkg/.Main  \n"
        assertEquals(
            "* Recent #0: Task{1 #5 A=$pkg U=0} | realActivity=$pkg/.Main",
            summarizeRecentsTasks(dump, pkg, 300),
        )
    }

    @Test
    fun saysThatNoLineNamesThePackage() {
        assertEquals("none names $pkg", summarizeRecentsTasks("Recent tasks:\n  * other\n", pkg, 300))
        assertEquals("none names $pkg", summarizeRecentsTasks("", pkg, 300))
    }

    @Test
    fun cutsLongOutputAtTheMaximum() {
        val dump = List(20) { "task $it $pkg" }.joinToString("\n")
        assertEquals(40, summarizeRecentsTasks(dump, pkg, 40).length)
    }

    @Test
    fun aPackageThatIsOnlyAPrefixOfAnotherNameStillMatchesByContainment() {
        assertEquals("A=$pkg.debug", summarizeRecentsTasks("A=$pkg.debug\n", pkg, 300))
    }
}
