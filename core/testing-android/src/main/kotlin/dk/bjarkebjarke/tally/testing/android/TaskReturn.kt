package dk.bjarkebjarke.tally.testing.android

fun activityRecords(
    dumpsys: String,
    pkg: String,
): Set<String> = dumpsys.lines().filter { pkg in it }.toSet()

fun summarizeSystemLog(
    log: String,
    pkg: String,
    max: Int,
): String = log.take(max).ifEmpty { pkg }

/** What the device held when the return failed. */
data class ReturnState(
    val pid: String?,
    val tasks: String,
    val log: String,
    val screen: String,
)

fun returnFailureMessage(
    pkg: String,
    why: String,
    state: ReturnState,
): String = "$pkg $why $state"
