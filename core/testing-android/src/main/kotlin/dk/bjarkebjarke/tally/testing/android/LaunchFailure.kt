package dk.bjarkebjarke.tally.testing.android

private val RESUMED = Regex("""ResumedActivity[=:] ?ActivityRecord\{\w+ u\d+ (\S+)""")
private val FOCUSED = Regex("""mCurrentFocus=Window\{\w+ u\d+ ([^}]+)\}""")

/**
 * M2-302 (#1567): what has the screen, from `dumpsys activity activities` and `dumpsys window`: the resumed activity
 * and the focused window. The window names what no activity does: a system dialog such as "Application Not Responding".
 */
fun summarizeFront(
    activities: String,
    windows: String,
): String = "resumed ${RESUMED.names(activities)}; focused ${FOCUSED.names(windows)}"

private fun Regex.names(dump: String): String =
    findAll(dump)
        .map { it.groupValues[1] }
        .distinct()
        .joinToString(", ")
        .ifEmpty { "none" }

/** What the device held when the launch failed. */
data class LaunchState(
    val front: String,
    val pid: String?,
    val tasks: String,
    val log: String,
    val screen: String,
    val fullLog: String,
)

/**
 * One line each, as [returnFailureMessage]: `failing_tests.py` keeps 5 lines and cuts each at
 * 300 characters. The uncut log follows them, for the test report: a line's reason stands at its start.
 */
fun launchFailureMessage(
    pkg: String,
    waitedMs: Long,
    state: LaunchState,
): String =
    "$pkg did not come to the front within $waitedMs ms\n" +
        "App process: ${state.pid ?: "none"}; in front: ${state.front}\n" +
        "Recents tasks: ${state.tasks}\n" +
        "System log: ${state.log}\n" +
        "The device showed: ${state.screen}\n" +
        "Whole system log:\n${state.fullLog}"
