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
    fun theFailureHasFiveLinesWithWhatWasInFront() {
        val state = LaunchState(front = "f", pid = null, tasks = "t", log = "l", screen = "s")
        assertEquals(
            listOf(
                "$pkg did not come to the front within 20000 ms",
                "In front: f; app process: none",
                "Recents tasks: t",
                "System log: l",
                "The device showed: s",
            ),
            launchFailureMessage(pkg, 20_000, state).lines(),
        )
    }

    @Test
    fun theFailureNamesTheProcessWhenThereIsOne() {
        val state = LaunchState(front = "f", pid = "4242", tasks = "t", log = "l", screen = "s")
        assertEquals("In front: f; app process: 4242", launchFailureMessage(pkg, 1, state).lines()[1])
    }
}
