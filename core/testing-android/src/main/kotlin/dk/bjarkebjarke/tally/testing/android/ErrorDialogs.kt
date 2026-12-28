package dk.bjarkebjarke.tally.testing.android

/** Closes the system error dialog that holds the window focus. */
fun closeErrorDialogs(
    shell: (String) -> String,
    ownPackage: String,
    clock: PollClock,
) {
    // Not yet: reads only.
    require(ownPackage.isNotEmpty() && clock.now() >= 0)
    shell(WINDOW_DUMP_COMMAND)
}
