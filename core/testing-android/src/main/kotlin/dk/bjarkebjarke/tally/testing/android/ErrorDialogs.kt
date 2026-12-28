package dk.bjarkebjarke.tally.testing.android

/** How long the dialogs of stopped processes may take to go. */
private const val CLOSE_TIMEOUT_MS = 5_000L

// The process of the focused "not responding" or "has stopped" dialog, as `dumpsys window` titles its window.
private val FOCUSED_ERROR_DIALOG =
    Regex("mCurrentFocus=Window\\{\\S+ \\S+ Application (?:Not Responding|Error): ([\\w.:]+)\\}")

/**
 * Closes the system error dialog that holds the window focus (M2-306.1, #1587): behind it the app's window has no
 * focus, so a keyboard asked for is not shown. In the failure of #1587 the CI emulator's launcher had stopped
 * responding; stopping a process takes its dialog with it. A dialog of [ownPackage] or its test package is left (a
 * real failure, and stopping it would stop the tests), as is one of the system process, whose name is no package. A
 * dialog that stays is left too: the caller's own failure names the focused window.
 */
fun closeErrorDialogs(
    shell: (String) -> String,
    ownPackage: String,
    clock: PollClock,
) {
    val stopped = mutableSetOf<String>()
    pollUntil(
        CLOSE_TIMEOUT_MS,
        clock,
        read = {
            FOCUSED_ERROR_DIALOG
                .find(shell(WINDOW_DUMP_COMMAND))
                ?.groupValues
                ?.get(1)
                ?.substringBefore(':')
                ?.takeIf { '.' in it && it != ownPackage && it != "$ownPackage.test" }
        },
        accept = { name ->
            if (name != null && stopped.add(name)) shell("am force-stop $name")
            name == null
        },
    )
}
