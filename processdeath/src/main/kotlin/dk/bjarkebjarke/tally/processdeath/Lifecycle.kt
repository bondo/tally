package dk.bjarkebjarke.tally.processdeath

import android.content.Intent
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import dk.bjarkebjarke.tally.testing.android.ReturnState
import dk.bjarkebjarke.tally.testing.android.activityRecords
import dk.bjarkebjarke.tally.testing.android.killFailureMessage
import dk.bjarkebjarke.tally.testing.android.killUntilDead
import dk.bjarkebjarke.tally.testing.android.logcatSince
import dk.bjarkebjarke.tally.testing.android.pollUntil
import dk.bjarkebjarke.tally.testing.android.returnFailureMessage
import dk.bjarkebjarke.tally.testing.android.summarizeSystemLog

// Covers the way out of the front and the activity's stop, which the system may put off for some seconds.
private const val KILL_MS = 30_000L
private const val LOG_MAX = 270

/** Landscape, then back to portrait: the activity is destroyed and recreated each time. */
fun AppDriver.rotateAndBack() {
    device.setOrientationLeft()
    device.waitForIdle()
    device.setOrientationNatural()
    device.waitForIdle()
}

/**
 * The system's background kill: Home, then `am kill`, which ends the process of a package only once the system holds
 * it safe to kill, and leaves its task in Recents. Sent until the process is gone ([killUntilDead]): until the activity
 * has stopped, and so handed its saved state over, the command does nothing. Fails when the process is still alive
 * afterwards.
 */
fun AppDriver.killProcess() {
    val before = checkNotNull(pid()) { "${AppDriver.PACKAGE} has no process to kill" }
    val started = System.currentTimeMillis()
    device.pressHome()
    val died = killUntilDead(KILL_MS, RealClock, before, { pid() }) { shell("am kill ${AppDriver.PACKAGE}") }
    check(died) {
        val adj = shell("cat /proc/$before/oom_score_adj").trim()
        failure("pid $before survived am kill for $KILL_MS ms, oom_score_adj $adj", started, ::killFailureMessage)
    }
}

/**
 * Back to the app's task, as a tap on the launcher icon does: the launcher's intent brings the task to the front,
 * and the system starts a new process and restores the activity from its saved state.
 * M2-210 (#1061): not by a tap in Recents. There the return depended on where the launcher had drawn the card: with
 * Tally still the most recent task, neither tap brought it back and the device ended on Home.
 * The activity records must be the ones from before: an activity started anew would have no state to lose, and a test
 * that only asserts that nothing was written would then pass without proving anything.
 */
fun AppDriver.returnToTask() {
    val started = System.currentTimeMillis()
    val before = records()
    check(before.isNotEmpty()) { "${AppDriver.PACKAGE} has no activity to come back to; tasks: ${recentsTasks()}" }
    startApp(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    check(device.wait(Until.hasObject(By.pkg(AppDriver.PACKAGE).depth(0)), AppDriver.LAUNCH_MS)) {
        failure("not in front within ${AppDriver.LAUNCH_MS} ms", started)
    }
    // The window can show before the process does (the system's starting window), with nothing restored yet.
    checkNotNull(
        pollUntil(AppDriver.LAUNCH_MS, RealClock, { pid() }) { it != null },
    ) { failure("no new process", started) }
    val after = records()
    check(after == before) { failure("activity records $before became $after", started) }
}

internal fun AppDriver.records(): Set<String> = activityRecords(shell("dumpsys activity activities"), AppDriver.PACKAGE)

private fun AppDriver.failure(
    why: String,
    started: Long,
    message: (String, String, ReturnState) -> String = ::returnFailureMessage,
): String {
    val log = shell(logcatSince(started))
    val state =
        ReturnState(
            pid = pid(),
            tasks = recentsTasks(),
            log = summarizeSystemLog(log, AppDriver.PACKAGE, LOG_MAX),
            screen = device.screenSummary(),
        )
    return message(AppDriver.PACKAGE, why, state)
}
