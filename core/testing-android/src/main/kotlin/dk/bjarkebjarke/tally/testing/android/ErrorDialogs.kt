package dk.bjarkebjarke.tally.testing.android

/** How long the dialogs of stopped processes may take to go. */
private const val CLOSE_TIMEOUT_MS = 5_000L

// The process of the focused "not responding" or "has stopped" dialog, as `dumpsys window` titles its window.
private val FOCUSED_ERROR_DIALOG =
    Regex("mCurrentFocus=Window\\{\\S+ \\S+ Application (?:Not Responding|Error): ([\\w.:]+)\\}")

private const val FOCUSED_WINDOW = "mCurrentFocus=Window{"

/**
 * Closes the system error dialog that holds the window focus (M2-306.1, #1587): behind it the app's window has no
 * focus, so a keyboard asked for is not shown. In the failure of #1587 the CI emulator's launcher had stopped
 * responding; stopping a process takes its dialog with it (a persistent process, as the system UI's, is not stopped by
 * this). A dialog of [ownPackage] or its test package is left (a
 * real failure, and stopping it would stop the tests), as is one of the system process, whose name is no package. A
 * dialog that stays is left too: the caller's own failure names the focused window. Returns the packages stopped.
 */
fun closeErrorDialogs(
    shell: (String) -> String,
    ownPackage: String,
    clock: PollClock,
): Set<String> {
    val stopped = mutableSetOf<String>()
    pollUntil(
        CLOSE_TIMEOUT_MS,
        clock,
        read = { shell(WINDOW_DUMP_COMMAND) },
        accept = { windows ->
            val name =
                FOCUSED_ERROR_DIALOG
                    .find(windows)
                    ?.groupValues
                    ?.get(1)
                    ?.substringBefore(':')
            if (name == null) {
                // After a stop, no focused window can be the moment before the next dialog takes it.
                stopped.isEmpty() || FOCUSED_WINDOW in windows
            } else {
                val left = '.' !in name || name == ownPackage || name == "$ownPackage.test"
                if (!left && stopped.add(name)) shell("am force-stop $name")
                left
            }
        },
    )
    return stopped
}
