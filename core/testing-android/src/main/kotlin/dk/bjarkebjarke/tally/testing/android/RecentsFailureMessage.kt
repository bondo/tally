package dk.bjarkebjarke.tally.testing.android

/**
 * M2-102.1 (R1-01): the failure of the Recents return, one line each (failing_tests.py keeps 5 lines of a message and
 * cuts each at 300 characters). [before] is the screen the steps started on, [after] the one they ended on: the steps'
 * last tap can close Recents to Home, so the end screen alone does not say where they ran.
 */
fun recentsFailureMessage(
    pkg: String,
    failures: List<String>,
    tasks: String,
    before: String,
    after: String,
): String =
    "$pkg did not come back from Recents: ${failures.joinToString("; ")}\n" +
        "Recents tasks: $tasks\n" +
        "Before the steps: $before\n" +
        "The device showed: $after"
