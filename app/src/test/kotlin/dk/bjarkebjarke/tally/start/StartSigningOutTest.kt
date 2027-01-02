package dk.bjarkebjarke.tally.start

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.account.AccountRoute
import dk.bjarkebjarke.tally.account.AccountViewModel
import dk.bjarkebjarke.tally.account.IdleServer
import dk.bjarkebjarke.tally.account.YourNameViewModel
import dk.bjarkebjarke.tally.account.idleDeleteAccount
import dk.bjarkebjarke.tally.account.idleDeleteAccountViewModel
import dk.bjarkebjarke.tally.account.idleExportViewModel
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.DeletionMarker
import dk.bjarkebjarke.tally.domain.session.Authentication
import dk.bjarkebjarke.tally.domain.session.LocalUserData
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.SignOutTiming
import dk.bjarkebjarke.tally.domain.start.NameState
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCrashReports
import dk.bjarkebjarke.tally.testing.FakeDeletionMarker
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakeNameState
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.FakeUpdateGate
import dk.bjarkebjarke.tally.trace.AndroidSectionTracer
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

// trace: M2-381.2.1 AUTH-03.1

/**
 * M2-381.2.1: a start made while a sign-out still runs (its activity is gone) shows Account, which follows it. The
 * name source is silent, as a Firestore instance that is terminating answers no new listener.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class StartSigningOutTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val applicationScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val session = FakeSessionState(signedIn = true)
    private val update = FakeUpdateGate()
    private val connectivity = FakeConnectivity()
    private val time = TestTimeSource()
    private val cleared = CompletableDeferred<Boolean>()
    private val signOut =
        SignOut(
            connectivity,
            object : LocalUserData by FakeLocalUserData() {
                override suspend fun clear() = cleared.await()
            },
            object : Authentication by FakeAuthentication() {
                override fun signOut() {
                    session.signedIn = false
                }
            },
            FakeGoogleCredentials(),
            applicationScope,
            SignOutTiming(timeSource = time),
        )

    /** The deletion check of the start cannot end while its marker is not read. */
    private val unreadMarker =
        object : DeletionMarker by FakeDeletionMarker() {
            override suspend fun uid(): String? = awaitCancellation()
        }

    @After
    fun endTheApplicationScope() {
        applicationScope.cancel()
    }

    private fun text(id: Int) = context.getString(id)

    private val signOutRow get() = compose.onNode(hasText(text(R.string.account_sign_out)) and hasClickAction())

    /** The clear has started and hangs, as when the activity that asked is destroyed during it. */
    private fun aSignOutRuns() {
        applicationScope.launch { signOut.discardingUnsentChanges() }
        time += 10.seconds
    }

    /** The real start, by default over a silent name source, with the real Account route over the same [signOut]. */
    private fun start(
        name: NameState = NameState { flow { awaitCancellation() } },
        deletionMarker: DeletionMarker = FakeDeletionMarker(),
        server: IdleServer = IdleServer(),
    ): StartViewModel {
        val viewModel =
            StartViewModel(
                update,
                session,
                LaterGates(
                    FakeEmailVerification(),
                    name,
                    FakeHouseholdNotices(),
                    AndroidSectionTracer,
                    signOut,
                ),
                applicationScope,
                ResumeDeletion(idleDeleteAccount(answers = server, marker = deletionMarker), FakeAccountProfiles()),
                StartListDeletes(FakeLists("me"), noPrune(), noneLost(), applicationScope),
            )
        val account =
            AccountViewModel(
                FakeAccountProfiles(AccountProfile("Sam", "sam@example.com")),
                FakeCrashReports(),
                signOut,
                idleDeleteAccount(connectivity),
                session,
            )
        val yourName = YourNameViewModel(FakeProfileRepository(), connectivity, SavedStateHandle())
        val delete = idleDeleteAccountViewModel(connectivity)
        val export = idleExportViewModel(connectivity)
        compose.setContent {
            TallyAppNoOps(
                viewModel,
                account = { onBack, onChangePassword, onTurnOnTwoStep, onHousehold ->
                    AccountRoute(
                        account,
                        yourName,
                        delete,
                        export,
                        onBack,
                        onChangePassword,
                        onTurnOnTwoStep,
                        onHousehold,
                        {},
                    )
                },
            )
        }
        return viewModel
    }

    @Test
    fun aStartDuringASignOutShowsAccountWhichSaysThatItStillRuns() {
        aSignOutRuns()
        start()
        signOutRow.assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.account_sign_out_slow)).assertExists()
    }

    @Test
    fun aStartWithNoSignOutRunningStaysOnTheBackground() {
        val viewModel = start()
        signOutRow.assertDoesNotExist()
        viewModel.uiState.value shouldBe StartUiState.Loading
    }

    @Test
    fun accountStaysWhileTheGatesAnswerButTheDeletionCheckHasNot() {
        aSignOutRuns()
        val viewModel = start(FakeNameState(), unreadMarker)
        viewModel.uiState.value shouldBe StartUiState.SigningOut
        signOutRow.assertIsNotEnabled()
    }

    // trace: M3-13.3.1.1

    /** Signing out cancels the deletion, so the start does not say that it goes on. */
    @Test
    fun accountStaysAlsoWhileAnUnfinishedDeletionGoesOn() {
        aSignOutRuns()
        val viewModel =
            start(FakeNameState(), FakeDeletionMarker(saved = "me"), IdleServer(hold = CompletableDeferred()))
        compose.waitForIdle()
        viewModel.deletion.value shouldBe ResumeState.Deleting
        viewModel.uiState.value shouldBe StartUiState.SigningOut
        signOutRow.assertIsNotEnabled()
    }

    @Test
    fun theSignOutThatEndsSignedOutOpensSignIn() {
        aSignOutRuns()
        val viewModel = start()
        cleared.complete(true)
        compose.waitForIdle()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.SignIn)
        signOutRow.assertDoesNotExist()
    }

    @Test
    fun aSignOutThatFailsIsToldOnAccountAndCanBeTriedAgain() {
        aSignOutRuns()
        start()
        cleared.complete(false)
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.account_sign_out_failed)).assertExists()
        signOutRow.assertIsEnabled()
    }

    /** The clear dropped the instance, so the name source answers again: the user is still signed in, on the home. */
    @Test
    fun theGatesAnsweringAfterAFailedSignOutOpenTheHome() {
        val saved = MutableSharedFlow<Boolean>(replay = 1)
        aSignOutRuns()
        val viewModel = start(NameState { saved })
        cleared.complete(false)
        saved.tryEmit(true)
        compose.waitForIdle()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
        signOutRow.assertDoesNotExist()
    }

    /** Account only stands in until the gates answer. */
    @Test
    fun anUpdateRequiredReplacesAccountOnceTheGatesAnswer() {
        update.required = true
        aSignOutRuns()
        start(FakeNameState())
        compose.onNodeWithText(text(R.string.gate_update_title)).assertExists()
        signOutRow.assertDoesNotExist()
    }

    /** As the system's Back: no screen is under this one. */
    @Test
    fun theBackArrowLeavesTheApp() {
        aSignOutRuns()
        start()
        compose.onNodeWithContentDescription(text(R.string.account_back)).performClick()
        compose.waitForIdle()
        compose.activity.isFinishing shouldBe true
    }
}
