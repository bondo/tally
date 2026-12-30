package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// trace: M2-302.1

/**
 * #1567: the wait before `pm clear` counts the activities the system still holds. `dumpsys activity activities` also
 * names activities it let go of long ago, and those never go away, so counting them ends no wait.
 */
class HeldActivitiesTest {
    private val pkg = "dk.bjarkebjarke.tally"

    /**
     * Cut from the dumpsys of repeat run 52667217137 (API 34), taken after the app was rotated, stopped and cleared:
     * the launcher is the one activity left, and the app is named only in the history of rotations.
     */
    private val afterARotation =
        """
      topResumedActivity=ActivityRecord{ae7b6b3 u0 com.google.android.apps.nexuslauncher/.NexusLauncherActivity t7}
      * Hist  #0: ActivityRecord{ae7b6b3 u0 com.google.android.apps.nexuslauncher/.NexusLauncherActivity t7}
          * ActivityRecord{ae7b6b3 u0 com.google.android.apps.nexuslauncher/.NexusLauncherActivity t7}
    RotationHistory
      12-30 03:08:12.867 ROTATION_0 to ROTATION_90
        source=ActivityRecord{71cfc5a u0 dk.bjarkebjarke.tally/.MainActivity t8} SCREEN_ORIENTATION_UNSPECIFIED
      12-30 03:08:13.926 ROTATION_90 to ROTATION_0
        source=ActivityRecord{71cfc5a u0 dk.bjarkebjarke.tally/.MainActivity t8} SCREEN_ORIENTATION_UNSPECIFIED
        """

    @Test
    fun anActivityNamedOnlyInTheHistoryIsNotHeld() {
        assertEquals(emptySet<String>(), heldActivities(afterARotation, pkg))
    }

    /** An activity of a stopped app is held until its close animation ends, marked as finishing (`f`). */
    @Test
    fun aFinishingActivityStillInItsTaskIsHeld() {
        val closing = "      * Hist  #0: ActivityRecord{f09ef35 u0 dk.bjarkebjarke.tally/.MainActivity t148 f}\n"
        assertEquals(setOf("f09ef35 t148"), heldActivities(closing + afterARotation, pkg))
    }

    @Test
    fun aRemovedActivityAndAnotherPackagesAreNotHeld() {
        val dump =
            """
      * Hist  #0: ActivityRecord{aa u0 dk.bjarkebjarke.tally.processdeath/.Runner t1}
      * Hist  #1: ActivityRecord{bb u0 dk.bjarkebjarke.tally/.MainActivity t-1 f}
      mLastPausedActivity: ActivityRecord{cc u0 dk.bjarkebjarke.tally/.MainActivity t9}
            """
        assertEquals(emptySet<String>(), heldActivities(dump, pkg))
    }
}
