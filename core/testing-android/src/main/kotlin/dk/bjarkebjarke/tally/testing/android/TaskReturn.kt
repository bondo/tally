package dk.bjarkebjarke.tally.testing.android

private const val ELLIPSIS = "…"
private const val SEPARATOR = " | "
private const val MILLIS = 1000

/**
 * M2-210 (#1061): the activity records of [pkg] in `dumpsys activity activities`, each as "hash tN". A record outlives
 * its process, so the same set after a return means the system restored those activities and started none anew.
 */
fun activityRecords(
    dumpsys: String,
    pkg: String,
): Set<String> =
    Regex("""ActivityRecord\{(\w+) u\d+ ${Regex.escape(pkg)}/\S+ (t\d+)""")
        .findAll(dumpsys)
        .map { "${it.groupValues[1]} ${it.groupValues[2]}" }
        .toSet()

/**
 * The lines of a `logcat -v brief` dump that name [pkg] (not its `.processdeath` test module), then the crash messages
 * (not their stack frames), joined by " | " in at most [max] characters. When both do not fit, each gets half and what
 * one leaves unused goes to the other (R1-01: another process's crash must not push the package's lines out); each is
 * cut from its start, so its newest line stays.
 */
fun summarizeSystemLog(
    log: String,
    pkg: String,
    max: Int,
): String {
    val name = Regex("""${Regex.escape(pkg)}(?!\.processdeath)""")
    val (crashLines, otherLines) =
        log
            .lines()
            .filter { "\tat " !in it }
            .partition { it.startsWith("E/AndroidRuntime") }
    val named = otherLines.filter { name.containsMatchIn(it) }.joinToString(SEPARATOR) { it.trim() }
    val crash = crashLines.joinToString(SEPARATOR) { it.trim() }
    return when {
        named.isEmpty() && crash.isEmpty() -> {
            "nothing about $pkg"
        }

        named.isEmpty() -> {
            newest(crash, max)
        }

        crash.isEmpty() -> {
            newest(named, max)
        }

        else -> {
            val room = max - SEPARATOR.length
            val crashRoom = minOf(crash.length, maxOf(room / 2, room - named.length))
            newest(named, room - crashRoom) + SEPARATOR + newest(crash, crashRoom)
        }
    }
}

private fun newest(
    text: String,
    max: Int,
): String = if (text.length <= max) text else ELLIPSIS + text.takeLast(max - ELLIPSIS.length)

/** The command that reads the system's log from [millis] (the device's clock) on: nothing from before the return. */
fun logcatSince(millis: Long): String = logcatFrom(millis, "ActivityTaskManager:I ActivityManager:I AndroidRuntime:E")

/** The `logcat` command for the lines of [filter] from [millis] on. */
internal fun logcatFrom(
    millis: Long,
    filter: String,
): String {
    val since = "${millis / MILLIS}.${(millis % MILLIS).toString().padStart(3, '0')}"
    return "logcat -d -v brief -T $since $filter *:S"
}

/** What the device held when the return failed. */
data class ReturnState(
    val pid: String?,
    val tasks: String,
    val log: String,
    val screen: String,
)

/** One line each: `failing_tests.py` keeps 5 lines of a message and cuts each at 300 characters. */
fun returnFailureMessage(
    pkg: String,
    why: String,
    state: ReturnState,
): String = failureMessage("$pkg did not come back to its task: $why", state)

/** As [returnFailureMessage], for a process that was to be killed. */
fun killFailureMessage(
    pkg: String,
    why: String,
    state: ReturnState,
): String = failureMessage("$pkg was not killed: $why", state)

private fun failureMessage(
    headline: String,
    state: ReturnState,
): String =
    "$headline\n" +
        "Process: ${state.pid ?: "none"}\n" +
        "Recents tasks: ${state.tasks}\n" +
        "System log: ${state.log}\n" +
        "The device showed: ${state.screen}"

/**
 * #1567: the activities of [pkg] that the system still holds in a task: the `Hist` entries alone. A dumpsys also names
 * activities let go of long ago, such as the source of an earlier rotation, and those never go away.
 */
fun heldActivities(
    dumpsys: String,
    pkg: String,
): Set<String> =
    activityRecords(dumpsys.lines().filter { it.trimStart().startsWith("* Hist ") }.joinToString("\n"), pkg)
