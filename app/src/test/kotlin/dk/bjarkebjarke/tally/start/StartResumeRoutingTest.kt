package dk.bjarkebjarke.tally.start

import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.account.DeleteAccountError
import dk.bjarkebjarke.tally.account.DeleteAccountStep
import dk.bjarkebjarke.tally.account.DeleteAccountUiState
import dk.bjarkebjarke.tally.account.IdleServer
import dk.bjarkebjarke.tally.account.idleDeleteAccount
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.DeletionAnswer
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.SecondFactor
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_CODE_TAG
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_TITLE_TAG
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_VERIFY_TAG
import dk.bjarkebjarke.tally.secondfactor.SecondFactorHost
import dk.bjarkebjarke.tally.secondfactor.SecondFactorRoute
import dk.bjarkebjarke.tally.secondfactor.SecondFactorViewModel
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeDeletionMarker
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeNameState
import dk.bjarkebjarke.tally.testing.FakeSecondFactorResolver
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.FakeUpdateGate
import dk.bjarkebjarke.tally.trace.AndroidSectionTracer
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

// trace: M1-32.8 AUTH-04.2 AUTH-04.4
// trace: M2-49.3.4 AUTH-04.4 AUTH-09.3
// trace: M2-49.5.6 AUTH-04.4 AUTH-09.3

/** M1-32.8 (AUTH-04): the start finishes an unfinished account deletion before any start gate shows. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class StartResumeRoutingTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val session = FakeSessionState().apply { signedIn = true }
    private val name = FakeNameState()
    private val connectivity = FakeConnectivity()
    private val marker = FakeDeletionMarker(saved = "me")
    private var profile = AccountProfile("Sam", "sam@example.com", hasPassword = true)
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val home = context.getString(R.string.lists_empty_title)
    private val householdScreen = "the household screen"
    private val resolver = FakeSecondFactorResolver()
    private val secondFactor = SecondFactorViewModel(SecondFactor(connectivity, resolver))

    @After
    fun endTheScope() {
        scope.cancel()
    }

    /** The finish runs off the main thread: wait, letting the main looper run, until the gates show. */
    private fun awaitReady(viewModel: StartViewModel) {
        compose.waitUntil(AWAIT_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            viewModel.uiState.value is StartUiState.Ready
        }
        compose.waitForIdle()
    }

    private fun text(id: Int) = context.getString(id)

    private fun start(
        authAnswer: DeletionAnswer = DeletionAnswer.Done,
        ownerWithMembers: Boolean = false,
        hold: CompletableDeferred<Unit>? = null,
        reauthAnswer: PasswordAnswer = PasswordAnswer.Done,
    ): StartViewModel {
        val deleteAccount =
            idleDeleteAccount(connectivity, IdleServer(ownerWithMembers, authAnswer, hold), marker, reauthAnswer)
        val viewModel =
            StartViewModel(
                FakeUpdateGate(),
                session,
                LaterGates(FakeEmailVerification(), name, FakeHouseholdNotices(), AndroidSectionTracer),
                scope,
                ResumeDeletion(deleteAccount, FakeAccountProfiles(profile)),
                StartListDeletes(FakeLists("me"), noPrune(), noneLost(), scope),
            )
        compose.setContent {
            TallyAppNoOps(
                viewModel,
                household = { Text(householdScreen) },
                finishSecondFactor = { needed, content ->
                    SecondFactorHost(
                        needed,
                        viewModel::secondFactorShown,
                        viewModel::secondFactorDone,
                        viewModel::secondFactorExpired,
                        {
                            onBack,
                            onDone,
                            onStartAgain,
                            ->
                            SecondFactorRoute(secondFactor, onBack, onDone, onStartAgain)
                        },
                        content,
                    )
                },
            )
        }
        return viewModel
    }

    @Test
    fun withNoMarkerTheGatesShowAtOnce() {
        marker.saved = null
        start().uiState.value shouldBe StartUiState.Ready(StartStep.Home)
        compose.onNodeWithText(home).assertExists()
    }

    @Test
    fun aFinishedDeletionGoesOnToTheGates() {
        start().uiState.value shouldBe StartUiState.Ready(StartStep.Home)
    }

    @Test
    fun aRecentSignInIsAskedForBeforeTheNameGateAndTheHome() {
        name.isSaved = false
        val viewModel = start(DeletionAnswer.RecentSignInRequired)
        viewModel.uiState.value shouldBe
            StartUiState.FinishDeletion(DeleteAccountUiState(step = DeleteAccountStep.Password, required = true))
        compose.onNodeWithText(text(R.string.delete_account_password_note)).assertExists()
        compose.onNodeWithText(text(R.string.gate_name_title)).assertDoesNotExist()
        compose.onNodeWithText(home).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.delete_account_cancel)).assertDoesNotExist()
    }

    @Test
    fun offlineShowsTheMessageThatTheDeletionFinishesAtTheNextStartAndARetryGoesOn() {
        connectivity.online = false
        val viewModel = start()
        viewModel.uiState.value shouldBe
            StartUiState.FinishDeletion(
                DeleteAccountUiState(
                    error = DeleteAccountError.NeedsConnection,
                    finishesAtNextStart = true,
                    required = true,
                ),
            )
        compose.onNodeWithText(text(R.string.needs_connection)).assertExists()
        compose.onNodeWithText(text(R.string.delete_account_finishes_at_next_start)).assertExists()
        compose.onNodeWithText(home).assertDoesNotExist()
        connectivity.online = true
        compose.onNodeWithText(text(R.string.delete_account_try_again)).assertHasClickAction().performClick()
        awaitReady(viewModel)
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
        compose.onNodeWithText(home).assertExists()
    }

    @Test
    fun anOwnerWithOtherMembersGoesOnToTheGatesWithTransferFirstShownOnce() {
        val viewModel = start(ownerWithMembers = true)
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home, transferFirst = true)
        compose.onNodeWithText(text(R.string.delete_account_transfer_title)).assertExists()
        compose.onNodeWithText(text(R.string.delete_account_ok)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.delete_account_transfer_title)).assertDoesNotExist()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
        compose.onNodeWithText(home).assertExists()
    }

    @Test
    fun goToHouseholdAfterTheFinishOpensTheHouseholdOverTheHomeAndShowsWireframe38Once() {
        val viewModel = start(ownerWithMembers = true)
        compose.onNodeWithText(text(R.string.delete_account_go_to_household)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.delete_account_transfer_title)).assertDoesNotExist()
        compose.onNodeWithText(householdScreen).assertExists()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
    }

    @Test
    fun thePasswordCanBeShownAndHidden() {
        start(DeletionAnswer.RecentSignInRequired)
        compose.onNodeWithContentDescription(text(R.string.change_password_show_current)).performClick()
        compose.onNodeWithContentDescription(text(R.string.change_password_hide_current)).assertExists()
        compose.onNodeWithContentDescription(text(R.string.change_password_hide_current)).performClick()
        compose.onNodeWithContentDescription(text(R.string.change_password_show_current)).assertExists()
    }

    @Test
    fun aPasswordTypedAtThePromptAndDeleteAccountFinishTheDeletionAndGoOnToTheGates() {
        val viewModel = start(DeletionAnswer.RecentSignInRequired)
        compose.onNode(hasSetTextAction()).performTextInput("secret")
        compose.onNodeWithText(text(R.string.account_delete)).performClick()
        awaitReady(viewModel)
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
        compose.onNodeWithText(home).assertExists()
    }

    /** A two-step account at the required prompt: the password was right, so the code step follows (AUTH-04.4). */
    private fun atTheCodeStep(): StartViewModel {
        val viewModel = start(DeletionAnswer.RecentSignInRequired, reauthAnswer = PasswordAnswer.SecondFactorRequired)
        compose.onNode(hasSetTextAction()).performTextInput("secret")
        compose.onNodeWithText(text(R.string.account_delete)).performClick()
        // the host shows the code screen and spends the flag
        compose.waitUntil(AWAIT_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.onAllNodesWithTag(SECOND_FACTOR_TITLE_TAG).fetchSemanticsNodes().isNotEmpty()
        }
        return viewModel
    }

    @Test
    fun theCodeAcceptedAtTheCodeStepFinishesTheDeletionAndGoesOnToTheGates() {
        val viewModel = atTheCodeStep()
        viewModel.secondFactorDone()
        awaitReady(viewModel)
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
    }

    @Test
    fun anExpiredCodeAtTheCodeStepKeepsThePromptWithItsMessage() {
        val viewModel = atTheCodeStep()
        viewModel.secondFactorExpired()
        compose.waitUntil(AWAIT_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            (viewModel.uiState.value as? StartUiState.FinishDeletion)?.ui?.error != null
        }
        (viewModel.uiState.value as StartUiState.FinishDeletion).ui.error shouldBe
            DeleteAccountError.SecondFactorExpired
    }

    @Test
    fun theFinishShowsTheCodeScreenInsteadOfThePromptAndFinishesNothingYet() {
        atTheCodeStep()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertExists()
        compose.onNodeWithText(text(R.string.delete_account_password_note)).assertDoesNotExist()
        marker.saved shouldBe "me"
    }

    @Test
    fun anAcceptedCodeOnTheCodeScreenFinishesTheDeletionAndGoesOnToTheGates() {
        val viewModel = atTheCodeStep()
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput("482193")
        compose.onNodeWithTag(SECOND_FACTOR_VERIFY_TAG).performClick()
        awaitReady(viewModel)
        resolver.codes shouldBe listOf("482193")
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        compose.onNodeWithText(home).assertExists()
    }

    @Test
    fun anExpiredCodeOnTheCodeScreenReturnsToThePromptWithItsMessage() {
        resolver.answer = TotpAnswer.NotSignedIn
        atTheCodeStep()
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput("482193")
        compose.onNodeWithTag(SECOND_FACTOR_VERIFY_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.second_factor_expired_delete_account)).assertExists()
    }

    @Test
    fun backOnTheCodeScreenReturnsToThePromptWhichCannotBeCancelled() {
        atTheCodeStep()
        compose.onNodeWithContentDescription(text(R.string.account_back)).performClick()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.delete_account_password_note)).assertExists()
        compose.onNodeWithText(text(R.string.delete_account_cancel)).assertDoesNotExist()
    }

    // trace: M2-180.7
    @Test
    fun aSignOutAtThePromptShowsSignInAndTheNextSignInFindsNoPromptOrPassword() {
        val viewModel = start(DeletionAnswer.RecentSignInRequired)
        compose.onNode(hasSetTextAction()).performTextInput("secret")
        session.signedIn = false
        awaitReady(viewModel)
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.SignIn)
        compose.onNodeWithText(text(R.string.delete_account_password_note)).assertDoesNotExist()
        session.signedIn = true
        compose.waitForIdle()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
        compose.onNodeWithText(text(R.string.delete_account_password_note)).assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    @Test
    fun deleteAccountAtTheGoogleConfirmFinishesTheDeletionAndGoesOnToTheGates() {
        profile = AccountProfile("Sam", "sam@example.com", hasPassword = false)
        val viewModel = start(DeletionAnswer.RecentSignInRequired)
        viewModel.uiState.value shouldBe
            StartUiState.FinishDeletion(DeleteAccountUiState(step = DeleteAccountStep.Confirm, required = true))
        compose.onNodeWithText(text(R.string.delete_account_cancel)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.account_delete)).performClick()
        awaitReady(viewModel)
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
        compose.onNodeWithText(home).assertExists()
    }

    @Test
    fun wireframe38WaitsForTheHomeAndDoesNotShowOverAnotherGate() {
        compose.setContent { TallyAppNoOps(StartUiState.Ready(StartStep.Update, transferFirst = true)) }
        compose.onNodeWithText(text(R.string.delete_account_transfer_title)).assertDoesNotExist()
    }

    @Test
    fun whileTheResumeStillChecksNothingShowsAndTheGatesWaitForIt() {
        val hold = CompletableDeferred<Unit>()
        val viewModel = start(hold = hold)
        viewModel.uiState.value shouldBe StartUiState.Loading
        compose.onNodeWithText(home).assertDoesNotExist()
        hold.complete(Unit)
        awaitReady(viewModel)
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
        compose.onNodeWithText(home).assertExists()
    }

    private companion object {
        const val AWAIT_MS = 10_000L
    }
}
