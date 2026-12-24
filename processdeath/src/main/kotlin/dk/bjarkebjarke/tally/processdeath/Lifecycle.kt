package dk.bjarkebjarke.tally.processdeath

import android.content.Intent
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import dk.bjarkebjarke.tally.testing.android.ReturnState
import dk.bjarkebjarke.tally.testing.android.activityRecords
import dk.bjarkebjarke.tally.testing.android.logcatSince
import dk.bjarkebjarke.tally.testing.android.pollUntil
import dk.bjarkebjarke.tally.testing.android.returnFailureMessage
import dk.bjarkebjarke.tally.testing.android.summarizeSystemLog

private const val KILL_MS = 10_000L
private const val POLL_MS = 250L
private const val LOG_MAX = 270

/** Landscape, then back to portrait: the activity is destroyed and recreated each time. */
fun AppDriver.rotateAndBack() {
    device.setOrientationLeft()
    device.waitForIdle()
    device.setOrientationNatural()
    device.waitForIdle()
}

/**
 * The system's background kill: Home, then `am kill`, which ends the process of a package that is not in the
 * foreground and leaves its task in Recents. Fails when the process is still alive afterwards.
 */
fun AppDriver.killProcess() {
    val before = checkNotNull(pid()) { "${AppDriver.PACKAGE} has no process to kill" }
    device.pressHome()
    device.wait(Until.gone(By.pkg(AppDriver.PACKAGE).depth(0)), AppDriver.LAUNCH_MS)
    shell("am kill ${AppDriver.PACKAGE}")
    val deadline = System.currentTimeMillis() + KILL_MS
    while (pid() == before && System.currentTimeMillis() < deadline) Thread.sleep(POLL_MS)
    check(pid() != before) { "${AppDriver.PACKAGE} (pid $before) survived am kill" }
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

private fun AppDriver.records(): Set<String> = activityRecords(shell("dumpsys activity activities"), AppDriver.PACKAGE)

private fun AppDriver.failure(
    why: String,
    started: Long,
): String {
    val log = shell(logcatSince(started))
    val state =
        ReturnState(
            pid = pid(),
            tasks = recentsTasks(),
            log = summarizeSystemLog(log, AppDriver.PACKAGE, LOG_MAX),
            screen = device.screenSummary(),
        )
    return returnFailureMessage(AppDriver.PACKAGE, why, state)
}
