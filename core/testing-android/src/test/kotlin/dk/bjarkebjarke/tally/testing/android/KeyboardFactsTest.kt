package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// trace: M2-306
class KeyboardFactsTest {
    private val inputMethod =
        "  mCurMethodId=com.google.android.inputmethod.latin/.LatinIME\n" +
            "  mShowRequested=false mShowExplicitlyRequested=false mShowForced=false\n" +
            "  mImeBindingState=x mUnrelated=1\n" +
            "  mInputShown=false\n"
    private val windows =
        "  imeLayeringTarget=null\n" +
            "  mCurrentFocus=Window{1 u0 Application Not Responding: com.android.systemui}\n" +
            "  mFocusedApp=ActivityRecord{2 u0 dk.bjarkebjarke.tally/androidx.activity.ComponentActivity t9}\n"

    @Test
    fun readsTheKeyboardLogFromTheGivenTimeOn() {
        assertEquals(
            "logcat -d -v brief -T 12.005 InputMethodManager:V InputMethodManagerService:V ImeTracker:V " +
                "InsetsController:V ActivityManager:I AndroidRuntime:E *:S",
            keyboardLogSince(12_005),
        )
    }

    // With no argument the window dump starts with the last ANR's saved copy, whose focus lines would come first.
    @Test
    fun readsTheWindowsOfTheDisplaysOnlySoNoSavedAnrComesFirst() {
        assertEquals("dumpsys -t 5 window displays", WINDOW_DUMP_COMMAND)
    }

    @Test
    fun saysTheHostTheInputMethodStateTheFocusedWindowAndTheLog() {
        val log = "--------- beginning of main\nI/ImeTracker( 1): onFailed at PHASE_CLIENT_VIEW_SERVED\n\n"
        assertEquals(
            "keyboard host: window focus false\n" +
                "input_method: mShowRequested=false mShowExplicitlyRequested=false mShowForced=false " +
                "mInputShown=false mCurMethodId=com.google.android.inputmethod.latin/.LatinIME\n" +
                "windows: mCurrentFocus=Window{1 u0 Application Not Responding: com.android.systemui} | " +
                "mFocusedApp=ActivityRecord{2 u0 dk.bjarkebjarke.tally/androidx.activity.ComponentActivity t9}\n" +
                "keyboard log: I/ImeTracker( 1): onFailed at PHASE_CLIENT_VIEW_SERVED\n" +
                "I/ImeTracker( 1): onFailed at PHASE_CLIENT_VIEW_SERVED",
            keyboardFacts("window focus false", inputMethod, windows, log),
        )
    }

    @Test
    fun saysWhenNothingWasFound() {
        assertEquals(
            "keyboard host: h\ninput_method: nothing found\nwindows: nothing found\nkeyboard log: no line",
            keyboardFacts("h", "mUnrelated=1", "other", "--------- beginning of main\n"),
        )
    }

    @Test
    fun theShowStateComesFirstOnceAndSurvivesALongMethodId() {
        val dump =
            "mCurMethodId=${"m".repeat(400)}\n" +
                "mRequestedShowExplicitly=true mInputShown=false\nmInputShown=false\n"
        val state = keyboardFacts("h", dump, "x", "").lines()[1]
        assertTrue(
            state.startsWith("input_method: mRequestedShowExplicitly=true mInputShown=false mCurMethodId="),
            state,
        )
    }

    // The CI summary keeps a failure's first lines only, so the log's newest lines are on the fourth.
    @Test
    fun theLogsNewestLinesAreOnTheSummaryLine() {
        val log = "I/ImeTracker( 1): old " + "o".repeat(500) + "\nI/ImeTracker( 1): one\nI/ImeTracker( 1): two\n"
        val line = keyboardFacts("h", "x", "x", log).lines()[3]
        assertTrue(line.startsWith("keyboard log: I/ImeTracker( 1): two | I/ImeTracker( 1): one | "), line)
        assertTrue(line.length <= 300, line)
    }

    @Test
    fun aFailedReadIsShownAndNotReportedAsNothingFound() {
        val lines = keyboardFacts("h", "not read: denied", "not read: gone", "not read: closed").lines()
        assertEquals("input_method: not read: denied", lines[1])
        assertEquals("windows: not read: gone", lines[2])
        assertEquals("not read: closed", lines.last())
    }

    // executeShellCommand does not throw when the command fails.
    @Test
    fun anEmptyDumpIsAFailedRead() {
        val lines = keyboardFacts("h", "", " \n", "").lines()
        assertEquals("input_method: not read: no output", lines[1])
        assertEquals("windows: not read: no output", lines[2])
    }

    @Test
    fun aDumpThatGaveUpSaysSoBeforeWhatItHadPrinted() {
        val gaveUp = "*** SERVICE 'window' DUMP TIMEOUT (5000ms) EXPIRED ***"
        val lines = keyboardFacts("h", "\n$gaveUp\n", "  mCurrentFocus=Window{1}\n$gaveUp\n", "").lines()
        assertEquals("input_method: $gaveUp", lines[1])
        assertEquals("windows: $gaveUp mCurrentFocus=Window{1}", lines[2])
    }

    @Test
    fun eachSummaryLineStaysShortAndTheLogKeepsItsNewest() {
        val long = "x".repeat(400)
        val log = "I/ImeTracker( 1): old " + "o".repeat(5_000) + "\nI/ImeTracker( 1): newest\n"
        val facts = keyboardFacts(long, "mCurMethodId=$long", "mCurrentFocus=$long", log)
        assertTrue(facts.lines().take(4).all { it.length <= 300 }, facts.lines().take(4).toString())
        assertTrue(facts.endsWith("\nI/ImeTracker( 1): newest"), facts.takeLast(100))
        assertTrue(facts.length < 5_000, "${facts.length}")
    }
}
