package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// trace: M2-210
class TaskReturnTest {
    private val pkg = "dk.example.app"

    @Test
    fun readsEachActivityRecordOfThePackageOnce() {
        val dump =
            """
            * Hist  #0: ActivityRecord{1a2b3c u0 dk.example.app/.MainActivity t117}
              mResumedActivity: ActivityRecord{1a2b3c u0 dk.example.app/.MainActivity t117}
            * Hist  #1: ActivityRecord{9f8e7d u0 dk.example.app/dk.example.app.Other t117 f}
            """.trimIndent()
        assertEquals(setOf("1a2b3c t117", "9f8e7d t117"), activityRecords(dump, pkg))
    }

    @Test
    fun leavesOutOtherPackagesAlsoOnesThatStartWithTheName() {
        val dump =
            """
            ActivityRecord{aa u0 dk.example.app.processdeath/.Runner t1}
            ActivityRecord{bb u0 com.android.launcher/.Launcher t2}
            ActivityRecord{cc u0 dkXexampleXapp/.Main t3}
            """.trimIndent()
        assertEquals(emptySet<String>(), activityRecords(dump, pkg))
    }

    @Test
    fun keepsTheLogLinesThatNameThePackageAndTheCrashLines() {
        val log =
            """
            I/ActivityTaskManager(1): START u0 {cmp=dk.example.app/.MainActivity}
            I/ActivityManager(1): Start proc 9:com.other/u0a1
            E/AndroidRuntime(9): java.lang.IllegalStateException: boom
            E/AndroidRuntime(9): 	at dk.other.Main.run(Main.kt:1)
            """.trimIndent()
        assertEquals(
            "I/ActivityTaskManager(1): START u0 {cmp=dk.example.app/.MainActivity} | " +
                "E/AndroidRuntime(9): java.lang.IllegalStateException: boom",
            summarizeSystemLog(log, pkg, 300),
        )
    }

    @Test
    fun leavesOutTheTestModulesLinesAndKeepsTheCrashForLast() {
        val log =
            """
            E/AndroidRuntime(9): java.lang.IllegalStateException: boom
            I/ActivityManager(1): Process $pkg (pid 9) has died
            I/ActivityManager(1): Start proc 8:$pkg.processdeath/u0a2
            """.trimIndent()
        assertEquals(
            "I/ActivityManager(1): Process $pkg (pid 9) has died | " +
                "E/AndroidRuntime(9): java.lang.IllegalStateException: boom",
            summarizeSystemLog(log, pkg, 300),
        )
    }

    @Test
    fun cutsALongLogFromTheStartSoTheNewestLineStays() {
        val log = (1..50).joinToString("\n") { "I/ActivityManager(1): $pkg event $it" }
        val summary = summarizeSystemLog(log, pkg, 100)
        assertEquals(100, summary.length)
        assertTrue(summary.startsWith("…"))
        assertTrue(summary.endsWith("event 50"))
    }

    @Test
    fun otherProcessesCrashesDoNotPushThePackagesLinesOut() {
        val crashes = (1..4).map { "E/AndroidRuntime(7): java.lang.RuntimeException: launcher crash number $it" }
        val own = listOf("I/ActivityTaskManager(1): START $pkg", "I/ActivityManager(1): Start proc $pkg")
        val summary = summarizeSystemLog((crashes + own).joinToString("\n"), pkg, 200)
        assertEquals(200, summary.length)
        assertTrue(summary.contains(own.joinToString(" | ")))
        assertTrue(summary.endsWith("launcher crash number 4"))
    }

    @Test
    fun aShortCrashLeavesItsUnusedShareToThePackagesLines() {
        val own = (1..9).joinToString("\n") { "I/ActivityManager(1): $pkg event $it" }
        val summary = summarizeSystemLog("$own\nE/AndroidRuntime(7): boom", pkg, 150)
        assertEquals(150, summary.length)
        assertTrue(summary.endsWith("event 9 | E/AndroidRuntime(7): boom"))
    }

    @Test
    fun readsTheLogOnlyFromTheGivenTime() {
        assertEquals(
            "logcat -d -v brief -T 1798000000.007 ActivityTaskManager:I ActivityManager:I AndroidRuntime:E *:S",
            logcatSince(1_798_000_000_007),
        )
    }

    @Test
    fun saysSoWhenTheLogNamesNothing() {
        assertEquals("nothing about $pkg", summarizeSystemLog("I/ActivityManager(1): quiet", pkg, 100))
    }

    @Test
    fun theFailureHasFiveLinesWithWhatTheLauncherMessageLacked() {
        val message = returnFailureMessage(pkg, "did not come to the front", ReturnState(null, "t", "l", "s"))
        assertEquals(
            listOf(
                "$pkg did not come back to its task: did not come to the front",
                "Process: none",
                "Recents tasks: t",
                "System log: l",
                "The device showed: s",
            ),
            message.lines(),
        )
    }

    @Test
    fun theFailureNamesTheProcessWhenThereIsOne() {
        val message = returnFailureMessage(pkg, "why", ReturnState("4242", "t", "l", "s"))
        assertEquals("Process: 4242", message.lines()[1])
    }
}
