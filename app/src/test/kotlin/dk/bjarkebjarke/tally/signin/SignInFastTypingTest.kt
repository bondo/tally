package dk.bjarkebjarke.tally.signin

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.activity.ComponentActivity
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.drawnText
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.NothingToClear
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-413

/**
 * M2-413 (#1944): the startup measurement once read back only a part of what it had typed. These type into the real
 * email sign-in screen, on its real view model, as fast as a device can: the whole text must be there. Keys are what
 * `adb shell input text` sends; an input connection is what a soft keyboard uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class SignInFastTypingTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = PasswordAccount(FakeConnectivity(), FakePasswordAuthentication(), NothingToClear) { 0L }
    private val model by lazy { EmailSignInViewModel(account, FakeSessionState(signedIn = false), SavedStateHandle()) }

    private val email = "startup.measure@example.com"
    private val password = "ab-42-".repeat(4) // built from parts: a made-up value, no secret
    private val shown = "\u2022".repeat(password.length)

    private fun showScreen() {
        compose.setContent {
            TallyTheme(false) { EmailSignInRoute(model, EmailSignInActions({})) }
        }
        compose.waitForIdle()
    }

    private fun focus(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(tag).assertIsFocused() // the script waits for this before it types
        compose.mainClock.autoAdvance = false
    }

    private fun composeView(): View =
        (compose.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup).getChildAt(0)

    /** Every key of [text] on the focused view; [between] runs after each character. */
    private fun keys(
        text: String,
        between: (Int) -> Unit = {},
    ) {
        val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
        text.forEachIndexed { index, char ->
            compose.runOnUiThread {
                for (event in map.getEvents(charArrayOf(char))) composeView().dispatchKeyEvent(event)
            }
            between(index)
        }
    }

    /** [text] one character at a time through the focused field's input connection, as a soft keyboard sends it. */
    private fun commits(
        text: String,
        between: (Int) -> Unit = {},
    ) {
        var connection: InputConnection? = null
        compose.runOnUiThread { connection = composeView().onCreateInputConnection(EditorInfo()) }
        text.forEachIndexed { index, char ->
            compose.runOnUiThread { checkNotNull(connection).commitText(char.toString(), 1) }
            between(index)
        }
    }

    private fun settle() {
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    private fun drawn(tag: String) = compose.onNodeWithTag(tag).drawnText()

    private fun burst(text: String) {
        val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
        compose.runOnUiThread {
            for (event in map.getEvents(text.toCharArray())) composeView().dispatchKeyEvent(event)
        }
    }

    /** A touch on the field and every key of [text] in one turn of the UI thread: no frame, no idle wait between. */
    private fun tapAndBurst(
        tag: String,
        text: String,
    ) {
        val centre =
            compose
                .onNodeWithTag(tag)
                .fetchSemanticsNode()
                .boundsInRoot.center
        compose.mainClock.autoAdvance = false
        val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
        compose.runOnUiThread {
            val now = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val touch = MotionEvent.obtain(now, now, action, centre.x, centre.y, 0)
                touch.source = InputDevice.SOURCE_TOUCHSCREEN
                composeView().dispatchTouchEvent(touch)
                touch.recycle()
            }
            for (event in map.getEvents(text.toCharArray())) composeView().dispatchKeyEvent(event)
        }
    }

    @Test
    fun theEmailKeepsEveryKeyTypedRightAfterTheTap() {
        showScreen()
        tapAndBurst(EMAIL_FIELD_TAG, email)
        settle()
        drawn(EMAIL_FIELD_TAG) shouldBe email
        model.uiState.value.email shouldBe email
    }

    @Test
    fun thePasswordKeepsEveryKeyTypedRightAfterTheTap() {
        showScreen()
        tapAndBurst(PASSWORD_FIELD_TAG, password)
        settle()
        drawn(PASSWORD_FIELD_TAG) shouldBe shown
        model.uiState.value.password shouldBe password
    }

    @Test
    fun theEmailKeepsEveryKeyOfABurstWithNoFrameBetween() {
        showScreen()
        focus(EMAIL_FIELD_TAG)
        burst(email)
        settle()
        drawn(EMAIL_FIELD_TAG) shouldBe email
        model.uiState.value.email shouldBe email
    }

    @Test
    fun theEmailKeepsEveryKeyWithAFrameBetweenThem() {
        showScreen()
        focus(EMAIL_FIELD_TAG)
        keys(email) { compose.mainClock.advanceTimeByFrame() }
        settle()
        drawn(EMAIL_FIELD_TAG) shouldBe email
        model.uiState.value.email shouldBe email
    }

    @Test
    fun theEmailKeepsEveryCharacterOfAFastSoftKeyboard() {
        showScreen()
        focus(EMAIL_FIELD_TAG)
        commits(email) { if (it % 3 == 0) compose.mainClock.advanceTimeByFrame() }
        settle()
        drawn(EMAIL_FIELD_TAG) shouldBe email
        model.uiState.value.email shouldBe email
    }

    @Test
    fun thePasswordKeepsEveryKeyOfABurstWithNoFrameBetween() {
        showScreen()
        focus(PASSWORD_FIELD_TAG)
        burst(password)
        settle()
        drawn(PASSWORD_FIELD_TAG) shouldBe shown
        model.uiState.value.password shouldBe password
    }

    @Test
    fun thePasswordKeepsEveryKeyWithAFrameBetweenThem() {
        showScreen()
        focus(PASSWORD_FIELD_TAG)
        keys(password) { compose.mainClock.advanceTimeByFrame() }
        settle()
        drawn(PASSWORD_FIELD_TAG) shouldBe shown
        model.uiState.value.password shouldBe password
    }

    /** The control: a field written back late does lose keys typed this way, so these tests can see a loss. */
    @Test
    fun aFieldWrittenBackLateLosesKeys() {
        val later = Handler(Looper.getMainLooper())
        compose.setContent {
            var value by remember { mutableStateOf("") }
            TallyTheme(false) {
                OutlinedTextField(
                    value,
                    { typed -> later.postDelayed({ value = typed }, LATE_MS) },
                    Modifier.testTag(EMAIL_FIELD_TAG),
                )
            }
        }
        compose.waitForIdle()
        focus(EMAIL_FIELD_TAG)
        keys(email) { compose.mainClock.advanceTimeByFrame() }
        settle()
        drawn(EMAIL_FIELD_TAG).length shouldBeInRange (1 until email.length)
    }

    private companion object {
        const val LATE_MS = 50L
    }
}
