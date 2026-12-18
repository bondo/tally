package dk.bjarkebjarke.tally.testing.android

/**
 * R1-02: the lines of `dumpsys activity recents` that name [pkg], trimmed and joined by " | ", cut at [max] characters;
 * "none names <pkg>" when no line does (the task is not in Recents).
 */
fun summarizeRecentsTasks(
    dumpsys: String,
    pkg: String,
    max: Int,
): String =
    dumpsys
        .lines()
        .filter { it.contains(pkg) }
        .joinToString(" | ") { it.trim() }
        .ifEmpty { "none names $pkg" }
        .take(max)
