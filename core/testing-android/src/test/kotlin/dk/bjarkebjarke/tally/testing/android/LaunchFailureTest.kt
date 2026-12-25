package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// trace: M2-302
class LaunchFailureTest {
    private val pkg = "dk.example.app"

    @Test
    fun namesTheResumedActivityAndTheFocusedWindow() {
        val activities =
            """
            topResumedActivity=ActivityRecord{1a2b u0 com.android.launcher3/.Launcher t7}
              ResumedActivity: ActivityRecord{1a2b u0 com.android.launcher3/.Launcher t7}
            """.trimIndent()
        val windows = "  mCurrentFocus=Window{9f u0 com.android.launcher3/com.android.launcher3.Launcher}"
        assertEquals(
            "resumed com.android.launcher3/.Launcher; focused com.android.launcher3/com.android.launcher3.Launcher",
            summarizeFront(activities, windows),
        )
    }

    @Test
    fun namesASystemDialogOverTheApp() {
        val windows = "  mCurrentFocus=Window{9f u0 Application Not Responding: com.android.systemui}"
        assertEquals(
            "resumed none; focused Application Not Responding: com.android.systemui",
            summarizeFront("", windows),
        )
    }

    @Test
    fun leavesOutPausedActivitiesAndDisplaysWithoutFocus() {
        val activities =
            """
            mLastPausedActivity: ActivityRecord{aa u0 dk.example.app/.MainActivity t3}
            * Hist  #0: ActivityRecord{aa u0 dk.example.app/.MainActivity t3}
            """.trimIndent()
        assertEquals("resumed none; focused none", summarizeFront(activities, "mCurrentFocus=null"))
    }

    @Test
    fun theFailureStartsWithFiveLinesAndEndsWithTheWholeLog() {
        val state = LaunchState(front = "f", pid = null, tasks = "t", log = "l", screen = "s", fullLog = "a\nb")
        assertEquals(
            listOf(
                "$pkg did not come to the front within 20000 ms",
                "App process: none; in front: f",
                "Recents tasks: t",
                "System log: l",
                "The device showed: s",
                "Whole system log:",
                "a",
                "b",
            ),
            launchFailureMessage(pkg, 20_000, state).lines(),
        )
    }

    @Test
    fun theFailureNamesTheProcessWhenThereIsOne() {
        val state = LaunchState(front = "f", pid = "4242", tasks = "t", log = "l", screen = "s", fullLog = "")
        assertEquals("App process: 4242; in front: f", launchFailureMessage(pkg, 1, state).lines()[1])
    }

    /** `failing_tests.py` and the summary cut from the start: the reason a start was refused must survive whole. */
    @Test
    fun aLongLogLineIsKeptWhole() {
        val line = "W/ActivityTaskManager(1): Background activity launch blocked " + "x".repeat(600)
        val state = LaunchState(front = "f", pid = null, tasks = "t", log = "l", screen = "s", fullLog = line)
        assertEquals(line, launchFailureMessage(pkg, 1, state).lines().last())
    }
}
