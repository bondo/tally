package dk.bjarkebjarke.tally.join

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.domain.household.InviteLink
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val CODE = "Kq3ZtW9xLm2RbV7nPc4D_Zx8Qw1Er5Ty3Ui7Op9As2D"

// trace: M1-20.3 HH-03.2

/** M1-20.3 (HH-03): an opened link waits behind the start-up gates, then shows the join screen above the home. */
@RunWith(RobolectricTestRunner::class)
class JoinRoutingTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val pending = PendingInvite()
    private val home = context.getString(R.string.lists_empty_title)
    private val signIn = context.getString(R.string.app_tag)

    private var step by mutableStateOf<StartStep>(StartStep.SignIn)

    private fun show() =
        compose.setContent {
            val invite by pending.code.collectAsState()
            TallyAppNoOps(
                StartUiState.Ready(step),
                pendingInvite = invite,
                join = { code, onClose -> Button(onClose) { Text("join $code") } },
                onInviteClose = pending::clear,
            )
        }

    @Test
    fun aLinkOpenedWhileSignedOutShowsSignInAndThenTheJoinScreenWithTheSameCode() {
        pending.offer(InviteLink.of(CODE))
        show()
        compose.onNodeWithText(signIn).assertExists()
        compose.onNodeWithText("join $CODE").assertDoesNotExist()
        step = StartStep.VerifyEmail
        compose.onNodeWithText("join $CODE").assertDoesNotExist()
        step = StartStep.EnterName
        compose.onNodeWithText("join $CODE").assertDoesNotExist()
        step = StartStep.Home
        compose.onNodeWithText("join $CODE").assertExists()
    }

    @Test
    fun closingTheJoinScreenDropsTheCodeAndShowsTheHome() {
        step = StartStep.Home
        pending.offer(InviteLink.of(CODE))
        show()
        compose.onNodeWithText("join $CODE").performClick()
        compose.onNodeWithText("join $CODE").assertDoesNotExist()
        compose.onNodeWithText(home).assertExists()
        pending.code.value shouldBe null
    }

    @Test
    fun systemBackOnTheJoinScreenClosesItToo() {
        step = StartStep.Home
        pending.offer(InviteLink.of(CODE))
        show()
        compose.waitForIdle()
        compose.activity.onBackPressedDispatcher.onBackPressed()
        compose.waitForIdle()
        compose.onNodeWithText("join $CODE").assertDoesNotExist()
        pending.code.value shouldBe null
    }

    @Test
    fun withoutALinkTheHomeShowsAlone() {
        step = StartStep.Home
        show()
        compose.onNodeWithText(home).assertExists()
    }
}
