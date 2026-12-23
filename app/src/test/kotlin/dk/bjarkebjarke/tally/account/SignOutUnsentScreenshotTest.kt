package dk.bjarkebjarke.tally.account

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dk.bjarkebjarke.tally.GoldenCase
import dk.bjarkebjarke.tally.GoldenCases
import dk.bjarkebjarke.tally.NoOpDeleteActions
import dk.bjarkebjarke.tally.NoOpExportActions
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.noOpAccountActions
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

// trace: M2-172 AUTH-03.3 AUTH-03.4

/**
 * M2-172 goldens of the "Sign out?" question over the Account screen: wireframe 39 (an unsent change is known) and 45
 * (the wait did not finish and none is known), in the six cases of [GoldenCases.online]. The question of an unfinished
 * account deletion is [SignOutQuestionScreenshotTest]'s.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SignOutUnsentScreenshotTest(
    private val name: String,
    private val question: SignOutQuestion,
    private val case: GoldenCase,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-h640dp-xhdpi")
        // The dialog is its own window, which ignores a LocalDensity override: the system font scale applies.
        RuntimeEnvironment.setFontScale(case.fontScale)
        compose.setContent {
            TallyTheme(case.dark) {
                AccountScreen(
                    AccountUiState(
                        AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true),
                        question = question,
                    ),
                    noOpAccountActions(),
                    YourNameUiState("Sam Jensen"),
                    YourNameActions({}, {}, {}, {}),
                    deleteActions = NoOpDeleteActions,
                    exportActions = NoOpExportActions,
                )
            }
        }
        // Two roots: the screen, then the dialog's own window; the golden is the dialog.
        compose.onAllNodes(isRoot()).assertCountEquals(2)
        compose.onAllNodes(isRoot())[1].captureGolden(case.fileName(name))
    }

    companion object {
        private val STATES =
            mapOf(
                "SignOutNotSentYet" to SignOutQuestion.NotSentYet,
                "SignOutMayNotBeSent" to SignOutQuestion.MayNotBeSent,
            )

        @JvmStatic
        @Parameters(name = "{0} {2}")
        fun parameters(): List<Array<Any>> =
            STATES.flatMap { (name, question) -> GoldenCases.online.map { arrayOf(name, question, it) } }
    }
}
