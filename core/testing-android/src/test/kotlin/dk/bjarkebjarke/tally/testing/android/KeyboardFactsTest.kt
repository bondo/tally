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
                "InsetsController:V ActivityManager:E *:S",
            keyboardLogSince(12_005),
        )
    }

    @Test
    fun saysTheHostTheInputMethodStateTheFocusedWindowAndTheLog() {
        val log = "--------- beginning of main\nI/ImeTracker( 1): onFailed at PHASE_CLIENT_VIEW_SERVED\n\n"
        assertEquals(
            "keyboard host: window focus false\n" +
                "input_method: mCurMethodId=com.google.android.inputmethod.latin/.LatinIME mShowRequested=false " +
                "mShowExplicitlyRequested=false mShowForced=false mInputShown=false\n" +
                "windows: mCurrentFocus=Window{1 u0 Application Not Responding: com.android.systemui} | " +
                "mFocusedApp=ActivityRecord{2 u0 dk.bjarkebjarke.tally/androidx.activity.ComponentActivity t9}\n" +
                "keyboard log:\n" +
                "I/ImeTracker( 1): onFailed at PHASE_CLIENT_VIEW_SERVED",
            keyboardFacts("window focus false", inputMethod, windows, log),
        )
    }

    @Test
    fun saysWhenNothingWasFound() {
        assertEquals(
            "keyboard host: h\ninput_method: nothing found\nwindows: nothing found\nkeyboard log:\nno line",
            keyboardFacts("h", "mUnrelated=1", "other", "--------- beginning of main\n"),
        )
    }

    @Test
    fun aFailedReadIsShownAndNotReportedAsNothingFound() {
        val lines = keyboardFacts("h", "not read: denied", "not read: gone", "not read: closed").lines()
        assertEquals("input_method: not read: denied", lines[1])
        assertEquals("windows: not read: gone", lines[2])
        assertEquals("not read: closed", lines.last())
    }

    @Test
    fun eachSummaryLineStaysShortAndTheLogKeepsItsNewest() {
        val long = "x".repeat(400)
        val log = "I/ImeTracker( 1): old " + "o".repeat(5_000) + "\nI/ImeTracker( 1): newest\n"
        val facts = keyboardFacts(long, "mCurMethodId=$long", "mCurrentFocus=$long", log)
        assertTrue(facts.lines().take(3).all { it.length <= 300 }, facts.lines().take(3).toString())
        assertTrue(facts.endsWith("\nI/ImeTracker( 1): newest"), facts.takeLast(100))
        assertTrue(facts.length < 5_000, "${facts.length}")
    }
}
