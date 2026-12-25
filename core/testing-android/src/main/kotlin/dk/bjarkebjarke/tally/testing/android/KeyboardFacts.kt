package dk.bjarkebjarke.tally.testing.android

/** `failing_tests.py` cuts a message line at 300 characters. */
private const val LINE_CHARS = 280

/** The most of the keyboard's log that goes into the report, its newest kept. */
private const val LOG_CHARS = 4_000

private val INPUT_METHOD_STATE =
    Regex(
        "\\b(mCurMethodId|mSystemReady|mInteractive|mCurFocusedWindow|mShowRequested|mShowExplicitlyRequested|" +
            "mShowForced|mInputShown|mIsInputViewShown|mImeWindowVis)=\\S+",
    )
private val FOCUS = Regex("\\b(mCurrentFocus|mFocusedApp)=.*")

/** The command that reads the keyboard's log from [millis] (the device's clock) on. */
fun keyboardLogSince(millis: Long): String =
    logcatFrom(
        millis,
        "InputMethodManager:V InputMethodManagerService:V ImeTracker:V InsetsController:V ActivityManager:E",
    )

/**
 * What the device held when the keyboard stayed away (M2-306, #1587): what the [host] activity says, the input
 * method's state from `dumpsys input_method`, the focused window and app from `dumpsys window` (a not-responding
 * dialog shows there), a short line each, then the keyboard's [log]. A read that failed says `not read: …`.
 */
fun keyboardFacts(
    host: String,
    inputMethodDump: String,
    windowDump: String,
    log: String,
): String {
    val state = found(inputMethodDump) { dump -> INPUT_METHOD_STATE.findAll(dump).joinToString(" ") { it.value } }
    val windows = found(windowDump) { dump -> FOCUS.findAll(dump).joinToString(" | ") { it.value.trim() } }
    val lines =
        log
            .lines()
            .filter { it.isNotBlank() && !it.startsWith("---------") }
            .joinToString("\n")
            .ifEmpty { "no line" }
    return "keyboard host: ${host.take(LINE_CHARS)}\n" +
        "input_method: $state\n" +
        "windows: $windows\n" +
        "keyboard log:\n${lines.takeLast(LOG_CHARS)}"
}

private fun found(
    dump: String,
    facts: (String) -> String,
): String =
    if (dump.startsWith("not read:")) {
        dump.take(LINE_CHARS)
    } else {
        facts(dump).take(LINE_CHARS).ifEmpty {
            "nothing found"
        }
    }
