package dk.bjarkebjarke.tally

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsPropertiesAndroid
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.signin.EmailSignInActions
import dk.bjarkebjarke.tally.signin.EmailSignInEdits
import dk.bjarkebjarke.tally.signin.EmailSignInScreen
import dk.bjarkebjarke.tally.signin.EmailSignInUiState
import dk.bjarkebjarke.tally.start.StartUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * M2-42: the startup measurement (M2-43) signs in once by driving the real email sign-in screen with uiautomator and
 * then checks that the home shows, on the benchmark build. uiautomator sees a test tag only as a resource id, so the
 * root exposes them, and the tags it taps are fixed here as literals: they are the script's contract.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class ScriptTagsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val exposed = SemanticsMatcher.expectValue(SemanticsPropertiesAndroid.TestTagsAsResourceId, true)

    @Test
    fun theRootExposesTestTagsAsResourceIdsInEveryState() {
        var state by mutableStateOf<StartUiState>(StartUiState.Loading)
        compose.setContent { TallyApp(state) }
        compose.onNode(exposed).assertExists()
        listOf(StartStep.Update, StartStep.SignIn, StartStep.VerifyEmail, StartStep.EnterName, StartStep.Home).forEach {
            state = StartUiState.Ready(it)
            compose.waitForIdle()
            compose.onNode(exposed).assertExists()
        }
    }

    @Test
    fun theSignInScreenTagsItsEmailButton() {
        compose.setContent { TallyApp(StartUiState.Ready(StartStep.SignIn)) }
        compose.onNodeWithTag("signin_email_button").assertHasClickAction()
    }

    @Test
    fun theEmailScreenTagsItsFieldsAndItsButton() {
        compose.setContent {
            TallyTheme {
                EmailSignInScreen(EmailSignInUiState(), EmailSignInActions({}), EmailSignInEdits({}, {}, {}, {}))
            }
        }
        compose.onNodeWithTag("email_signin_email").assert(hasSetTextAction())
        compose.onNodeWithTag("email_signin_password").assert(hasSetTextAction())
        compose.onNodeWithTag("email_signin_button").assertHasClickAction()
    }

    @Test
    fun theHomeHasItsTagAndTheSignInScreenDoesNot() {
        var step by mutableStateOf<StartStep>(StartStep.SignIn)
        compose.setContent { TallyApp(StartUiState.Ready(step)) }
        compose.onNodeWithTag("home").assertDoesNotExist()
        step = StartStep.Home
        compose.onNodeWithTag("home").assertExists()
    }
}
