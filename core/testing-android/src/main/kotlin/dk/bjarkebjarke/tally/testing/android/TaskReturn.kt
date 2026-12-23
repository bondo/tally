package dk.bjarkebjarke.tally.testing.android

private const val ELLIPSIS = "…"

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
 * (not their stack frames), joined by " | "; past [max] characters the start is cut, so a crash stays.
 */
fun summarizeSystemLog(
    log: String,
    pkg: String,
    max: Int,
): String {
    val named = Regex("""${Regex.escape(pkg)}(?!\.processdeath)""")
    val (crash, other) =
        log
            .lines()
            .filter { "\tat " !in it }
            .partition { it.startsWith("E/AndroidRuntime") }
    val joined = (other.filter { named.containsMatchIn(it) } + crash).joinToString(" | ") { it.trim() }
    if (joined.isEmpty()) return "nothing about $pkg"
    return if (joined.length <= max) joined else ELLIPSIS + joined.takeLast(max - ELLIPSIS.length)
}

fun logcatSince(millis: Long): String = "logcat -d $millis"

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
): String =
    "$pkg did not come back to its task: $why\n" +
        "Process: ${state.pid ?: "none"}\n" +
        "Recents tasks: ${state.tasks}\n" +
        "System log: ${state.log}\n" +
        "The device showed: ${state.screen}"
