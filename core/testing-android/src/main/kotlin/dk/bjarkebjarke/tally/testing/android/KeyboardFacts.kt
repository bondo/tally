package dk.bjarkebjarke.tally.testing.android

/** The command that reads the keyboard's log from [millis] (the device's clock) on. */
fun keyboardLogSince(millis: Long): String = logcatFrom(millis, "")

/** What the device held when the keyboard stayed away (M2-306, #1587). */
fun keyboardFacts(
    host: String,
    inputMethodDump: String,
    windowDump: String,
    log: String,
): String = listOf(host, inputMethodDump, windowDump, log).joinToString("")
