package dk.bjarkebjarke.tally

import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import dk.bjarkebjarke.tally.account.ChangePasswordEdits
import dk.bjarkebjarke.tally.account.ChangePasswordScreen
import dk.bjarkebjarke.tally.account.ChangePasswordUiState
import dk.bjarkebjarke.tally.account.DeleteAccountActions
import dk.bjarkebjarke.tally.account.DeleteAccountDialogs
import dk.bjarkebjarke.tally.account.DeleteAccountStep
import dk.bjarkebjarke.tally.account.DeleteAccountUiState
import dk.bjarkebjarke.tally.signin.CreateAccountEdits
import dk.bjarkebjarke.tally.signin.CreateAccountScreen
import dk.bjarkebjarke.tally.signin.CreateAccountUiState
import dk.bjarkebjarke.tally.signin.EmailSignInActions
import dk.bjarkebjarke.tally.signin.EmailSignInEdits
import dk.bjarkebjarke.tally.signin.EmailSignInScreen
import dk.bjarkebjarke.tally.signin.EmailSignInUiState
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowKeyCharacterMap

/**
 * A device's key map for letters: no character while Ctrl is down. Robolectric's types the letter instead, and the
 * field then takes a chord for typing.
 */
@Implements(KeyCharacterMap::class)
class CharacterlessKeys : ShadowKeyCharacterMap() {
    @Implementation
    fun get(
        keyCode: Int,
        metaState: Int,
    ): Int = if (metaState and KeyEvent.META_CTRL_ON != 0) 0 else 'a'.code + keyCode - KeyEvent.KEYCODE_A
}

/** What a text field draws, which for a hidden password is not what its semantics hold. */
internal fun SemanticsNodeInteraction.drawnText(): String {
    val results = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode()
        .config[SemanticsActions.GetTextLayoutResult]
        .action
        ?.invoke(results)
    return results
        .single()
        .layoutInput.text.text
}

// trace: M2-127.2.1

/**
 * M2-127.2.1: the four password screens on OutlinedSecureTextField. A hidden password is masked to the last character,
 * the field follows the view model (which empties it), and no password reaches the saved instance state.
 */
@RunWith(RobolectricTestRunner::class)
class PasswordTextFieldTest {
    @get:Rule
    val compose = createComposeRule()

    private var value by mutableStateOf("")
    private var visible by mutableStateOf(false)
    private val edits = mutableListOf<String>()

    private fun showField() =
        compose.setContent {
            TallyTheme(false) {
                PasswordTextField(
                    value,
                    {
                        edits += it
                        value = it
                    },
                    visible,
                    ImeAction.Done,
                )
            }
        }

    private fun drawn() = compose.onNode(hasSetTextAction()).drawnText()

    @Test
    fun aHiddenPasswordShowsNoCharacterNotEvenTheLastTyped() {
        showField()
        compose.mainClock.autoAdvance = false
        compose.onNode(hasSetTextAction()).performTextInput("q")
        compose.mainClock.advanceTimeByFrame()
        drawn() shouldBe BULLET
        compose.onNode(hasSetTextAction()).performTextInput("z")
        compose.mainClock.advanceTimeByFrame()
        drawn() shouldBe BULLET + BULLET
    }

    @Test
    fun aShownPasswordIsReadable() {
        value = "secret"
        visible = true
        showField()
        drawn() shouldBe "secret"
    }

    @Test
    fun eachEditReportsTheWholeText() {
        showField()
        compose.onNode(hasSetTextAction()).performTextInput("ab")
        compose.onNode(hasSetTextAction()).performTextInput("c")
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.waitForIdle()
        edits shouldBe listOf("ab", "abc", "")
    }

    /** A tap moves the cursor, and each view model takes a report for typing: it would clear the field's errors. */
    @Test
    fun movingTheCursorOrSelectingIsNoEdit() {
        value = "secret"
        showField()
        compose.onNode(hasSetTextAction()).performTextInputSelection(TextRange(2))
        compose.onNode(hasSetTextAction()).performTextInputSelection(TextRange(0, 4))
        compose.waitForIdle()
        edits shouldBe emptyList<String>()
    }

    /**
     * A hardware keyboard's undo and redo change a text field without running its InputTransformation, so the view
     * model would keep a password that the field no longer shows.
     */
    @Test
    @Config(shadows = [CharacterlessKeys::class])
    fun undoAndRedoKeepTheFieldAndTheValueInStep() {
        visible = true
        showField()
        compose.onNode(hasSetTextAction()).performTextInput("correct horse")
        val chords = listOf(listOf(Key.Z), listOf(Key.Y), listOf(Key.ShiftLeft, Key.Z))
        for (chord in chords) {
            compose.onNode(hasSetTextAction()).performKeyInput {
                keyDown(Key.CtrlLeft)
                chord.forEach { keyDown(it) }
                chord.reversed().forEach { keyUp(it) }
                keyUp(Key.CtrlLeft)
            }
            compose.waitForIdle()
            drawn() shouldBe "correct horse"
            value shouldBe "correct horse"
        }
    }

    @Test
    fun theFieldFollowsTheValueWithoutReportingItBack() {
        value = "old secret"
        visible = true
        showField()
        drawn() shouldBe "old secret"
        value = ""
        compose.waitForIdle()
        drawn() shouldBe ""
        value = "new"
        compose.waitForIdle()
        drawn() shouldBe "new"
        edits shouldBe emptyList<String>()
    }

    @Test
    fun emailSignInSavesNoPassword() =
        assertNothingSaved(1) {
            var password by remember { mutableStateOf("") }
            EmailSignInScreen(
                EmailSignInUiState(password = password),
                EmailSignInActions({}),
                EmailSignInEdits({}, { password = it }, {}, {}),
                googleEnabled = false,
            )
        }

    @Test
    fun createAccountSavesNoPassword() =
        assertNothingSaved(2) {
            var password by remember { mutableStateOf("") }
            CreateAccountScreen(
                CreateAccountUiState(password = password),
                {},
                CreateAccountEdits({}, {}, { password = it }, {}, {}),
            )
        }

    @Test
    fun changePasswordSavesNoPassword() =
        assertNothingSaved(0, 1) {
            var current by remember { mutableStateOf("") }
            var new by remember { mutableStateOf("") }
            ChangePasswordScreen(
                ChangePasswordUiState(currentPassword = current, newPassword = new),
                {},
                ChangePasswordEdits({ current = it }, { new = it }, {}, {}, {}),
            )
        }

    @Test
    fun deleteAccountSavesNoPassword() =
        assertNothingSaved(0) {
            var password by remember { mutableStateOf("") }
            DeleteAccountDialogs(
                DeleteAccountUiState(DeleteAccountStep.Password, password = password),
                DeleteAccountActions({}, {}, { password = it }, {}, {}, {}),
            )
        }

    /**
     * Types [SECRET] into each of the [passwords] fields (their places on the screen) and saves the instance
     * state: what recreation and process death would keep. The marker shows that the registry does collect.
     */
    private fun assertNothingSaved(
        vararg passwords: Int,
        screen: @Composable () -> Unit,
    ) {
        val registry = SaveableStateRegistry(null) { true }
        compose.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                rememberSaveable { MARKER }
                TallyTheme(false) { screen() }
            }
        }
        for (field in passwords) compose.onAllNodes(hasSetTextAction())[field].performTextInput(SECRET)
        compose.waitForIdle()
        val saved = compose.runOnIdle { registry.performSave() }.values.flatten()
        saved shouldContain MARKER
        saved.toString() shouldNotContain SECRET
    }

    private companion object {
        const val BULLET = "\u2022"
        const val SECRET = "correct horse battery"
        const val MARKER = "saved marker"
    }
}
