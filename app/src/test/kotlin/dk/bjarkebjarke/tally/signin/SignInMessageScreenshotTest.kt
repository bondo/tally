package dk.bjarkebjarke.tally.signin

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import dk.bjarkebjarke.tally.GoldenCase
import dk.bjarkebjarke.tally.GoldenCases
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.session.SessionNote
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

// trace: M2-140 AUTH-01.7 AUTH-10.3
// trace: M2-218.1.2 SYNC-03.1
// trace: M2-314 AUTH-09.3
// trace: M2-374 AUTH-02.2 AUTH-02.3

/**
 * M2-140 goldens of the sign-in screen's messages: wireframe 44 (the email has a password account), wireframe 01's
 * no-connection line and the lines for a code step (M2-314) and a session (M2-374) that ended, hosted in TallyApp as
 * [SignInScreenScreenshotTest] is, in the six cases of [GoldenCases.online].
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SignInMessageScreenshotTest(
    private val name: String,
    private val message: SignInMessage?,
    private val sessionEnd: SessionNote?,
    private val case: GoldenCase,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        RuntimeEnvironment.setQualifiers("+${case.language}-w360dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(case.fontScale)
        compose.setContent {
            TallyAppNoOps(
                StartUiState.Ready(StartStep.SignIn),
                darkTheme = case.dark,
                signIn = {
                    val state = SignInUiState(message = message)
                    SignInScreen(state, {}, {}, {}, googleEnabled = true, sessionEnd = sessionEnd)
                },
            )
        }
        compose.onRoot().captureGolden(case.fileName("SignInMessage$name"))
    }

    companion object {
        private val STATES =
            listOf(
                Triple("EmailHasPassword", SignInMessage.EmailHasPasswordAccount, null),
                Triple("NeedsConnection", SignInMessage.NeedsConnection, null),
                Triple("CodeStepEnded", SignInMessage.CodeStepEnded, null),
                Triple("SessionEnded", null, SessionNote.Ended),
                Triple("SessionEndedUnsent", null, SessionNote.EndedUnsentLost),
            )

        @JvmStatic
        @Parameters(name = "{0} {3}")
        fun parameters(): List<Array<Any?>> =
            STATES.flatMap { (name, message, end) -> GoldenCases.online.map { arrayOf(name, message, end, it) } }
    }
}
