package dk.bjarkebjarke.tally.testing.android

/** `failing_tests.py` cuts a message line at 300 characters. */
private const val LINE_CHARS = 280

/** The most of the keyboard's log that goes into the report, its newest kept. */
private const val LOG_CHARS = 3_800

/**
 * The command for the focused window and app. `displays` only: the whole dump starts with the last ANR's saved copy,
 * whose own focus lines would fill the report's line.
 */
const val WINDOW_DUMP_COMMAND = "dumpsys -t 5 window displays"

// What says whether a show was asked for and reached the screen, before the rest, so that the cut keeps it. Android
// versions name the request differently (mShowRequested, mShowExplicitlyRequested, mRequestedShowExplicitly).
private val SHOW_STATE =
    Regex(
        "\\b(mShowRequested|mShowExplicitlyRequested|mRequestedShowExplicitly|mShowForced|mInputShown|" +
            "mIsInputViewShown|mImeWindowVis)=\\S+",
    )
private val METHOD_STATE = Regex("\\b(mSystemReady|mInteractive|mCurFocusedWindow|mCurMethodId)=\\S+")
private val FOCUS = Regex("\\b(mCurrentFocus|mFocusedApp)=.*")

/** The command that reads the keyboard's log from [millis] (the device's clock) on. */
fun keyboardLogSince(millis: Long): String =
    logcatFrom(
        millis,
        "InputMethodManager:V InputMethodManagerService:V ImeTracker:V InsetsController:V ActivityManager:I " +
            "AndroidRuntime:E",
    )

/**
 * What the device held when the keyboard stayed away (M2-306, #1587): what the [host] activity says, the input
 * method's state from `dumpsys input_method`, the focused window and app from `dumpsys window` (a not-responding
 * dialog shows there), a short line each, then the keyboard's [log]: its newest lines on one short line, which the CI
 * summary keeps, and the whole below. A read that failed or printed
 * nothing says `not read: …`, and a dump that gave up says so first.
 */
fun keyboardFacts(
    host: String,
    inputMethodDump: String,
    windowDump: String,
    log: String,
): String {
    val state =
        found(inputMethodDump) { dump ->
            (SHOW_STATE.findAll(dump) + METHOD_STATE.findAll(dump)).map { it.value }.distinct().joinToString(" ")
        }
    val windows = found(windowDump) { dump -> FOCUS.findAll(dump).joinToString(" | ") { it.value.trim() } }
    val lines = log.lines().filter { it.isNotBlank() && !it.startsWith("---------") }
    val newest = lines.asReversed().joinToString(" | ").ifEmpty { "no line" }
    val summary =
        "keyboard host: ${host.take(LINE_CHARS)}\n" +
            "input_method: $state\n" +
            "windows: $windows\n" +
            "keyboard log: ${newest.take(LINE_CHARS)}"
    if (lines.isEmpty()) return summary
    return "$summary\n${lines.joinToString("\n").takeLast(LOG_CHARS)}"
}

private fun found(
    dump: String,
    facts: (String) -> String,
): String =
    when {
        dump.startsWith("not read:") -> {
            dump
        }

        dump.isBlank() -> {
            "not read: no output"
        }

        else -> {
            val gaveUp = dump.lineSequence().firstOrNull { "DUMP TIMEOUT" in it }
            listOfNotNull(gaveUp, facts(dump).ifEmpty { null }).joinToString(" ").ifEmpty { "nothing found" }
        }
    }.take(LINE_CHARS)
