package dk.bjarkebjarke.tally.testing.android

/** M2-102.1: stub. */
fun recentsFailureMessage(
    pkg: String,
    failures: List<String>,
    tasks: String,
    before: String,
    after: String,
): String = listOf(pkg, failures, tasks, before, after).joinToString("|")
