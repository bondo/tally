package dk.bjarkebjarke.tally.start

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.account.idleDeleteAccount
import dk.bjarkebjarke.tally.domain.config.MinVersionGate
import dk.bjarkebjarke.tally.domain.config.MinVersionRemote
import dk.bjarkebjarke.tally.domain.session.SessionState
import dk.bjarkebjarke.tally.domain.start.EmailVerification
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import dk.bjarkebjarke.tally.domain.start.NameState
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.domain.start.UpdateGate
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeMinVersionStore
import dk.bjarkebjarke.tally.testing.FakeNameState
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// trace: M2-79 SYNC-02.6
// trace: M2-79.2 SYNC-02.6
// trace: M1-60 START-01.1 START-01.4 AUTH-01.1 AUTH-02.1 AUTH-06.6 AUTH-12.3

/** M1-60 and M1-62: the start-up root routes over all gates of P10. The real [StartViewModel] runs against fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class StartRoutingTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val update = FakeUpdateGate()
    private val session = FakeSessionState()
    private val email = FakeEmailVerification()
    private val name = FakeNameState()
    private val notices = FakeHouseholdNotices()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val applicationScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val signIn = context.getString(R.string.app_tag)
    private val home = context.getString(R.string.lists_empty_title)

    @After
    fun endTheApplicationScope() {
        applicationScope.cancel()
    }

    private fun start(
        source: SessionState = session,
        update: UpdateGate = this.update,
        email: EmailVerification = this.email,
        name: NameState = this.name,
        notices: HouseholdNotices = this.notices,
    ): StartViewModel {
        val viewModel =
            StartViewModel(
                update,
                source,
                LaterGates(email, name, notices, AndroidSectionTracer, idleSignOut()),
                applicationScope,
                ResumeDeletion(idleDeleteAccount(), FakeAccountProfiles()),
                StartListDeletes(FakeLists("me"), noPrune(), noneLost(), applicationScope),
            )
        compose.setContent { TallyAppNoOps(viewModel) }
        return viewModel
    }

    // M2-79 (V4): a change the live rules rejected asks the gate again; an app below the live minimum lands on Update.
    @Test
    fun aRecheckReadsTheMinimumAgainAndAnAppBelowItLandsOnUpdate() {
        session.signedIn = true
        var live = INSTALLED
        val rechecks = UpdateRechecks()
        val remote = MinVersionRemote { Result.success(live) }
        val viewModel = start(update = rechecks.rechecked(MinVersionGate(remote, FakeMinVersionStore(), INSTALLED)))
        compose.onNodeWithText(home).assertExists()
        live = INSTALLED + 1
        rechecks.ask()
        compose.waitForIdle()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Update)
        compose.onNodeWithText(home).assertDoesNotExist()
    }

    @Test
    fun showsNeitherScreenUntilTheSessionIsKnown() {
        val viewModel = start()
        compose.onNodeWithText(signIn).assertDoesNotExist()
        compose.onNodeWithText(home).assertDoesNotExist()
        viewModel.uiState.value shouldBe StartUiState.Loading
    }

    @Test
    fun signedOutStartShowsSignIn() {
        session.signedIn = false
        val viewModel = start()
        compose.onNodeWithText(signIn).assertExists()
        compose.onNodeWithText(home).assertDoesNotExist()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.SignIn)
    }

    @Test
    fun signedInStartShowsTheHome() {
        session.signedIn = true
        val viewModel = start()
        compose.onNodeWithText(home).assertExists()
        // PR 311 R1-03: the screen title is a heading (stories.md: screen titles are headings).
        compose.onNodeWithText(context.getString(R.string.lists_title)).assert(isHeading)
        compose.onNodeWithText(context.getString(R.string.lists_empty_body)).assertExists()
        compose.onNodeWithText(signIn).assertDoesNotExist()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
    }

    @Test
    fun signingInAndOutWhileOpenReplacesTheScreen() {
        session.signedIn = false
        start()
        session.signedIn = true
        compose.onNodeWithText(home).assertExists()
        compose.onNodeWithText(signIn).assertDoesNotExist()
        session.signedIn = false
        compose.onNodeWithText(signIn).assertExists()
        compose.onNodeWithText(home).assertDoesNotExist()
    }

    /** PR 311 R1-04: a passed gate is not on the back stack, so system Back on the home leaves the app. */
    @Test
    fun backOnTheHomeAfterSigningInLeavesTheApp() {
        session.signedIn = false
        start()
        session.signedIn = true
        compose.onNodeWithText(home).assertExists()
        compose.activity.onBackPressedDispatcher
            .hasEnabledCallbacks()
            .shouldBe(false)
    }

    /** PR 311 R1-02 (checklist section 4): a failing session source opens sign-in instead of crashing the app. */
    @Test
    fun aFailingSessionSourceShowsSignIn() {
        val viewModel = start(SessionState { flow { throw IllegalStateException("session source failed") } })
        compose.onNodeWithText(signIn).assertExists()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.SignIn)
    }

    private fun text(id: Int) = context.getString(id)

    @Test
    fun anUpdateRequiredStopsEvenASignedInStart() {
        update.required = true
        session.signedIn = true
        val viewModel = start()
        compose.onNodeWithText(text(R.string.gate_update_title)).assertExists()
        compose.onNodeWithText(home).assertDoesNotExist()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Update)
    }

    @Test
    fun anUpdateRequiredStopsASignedOutStartToo() {
        update.required = true
        session.signedIn = false
        start().uiState.value shouldBe StartUiState.Ready(StartStep.Update)
        compose.onNodeWithText(signIn).assertDoesNotExist()
    }

    @Test
    fun anUnverifiedEmailShowsTheVerifyStep() {
        session.signedIn = true
        email.isVerified = false
        val viewModel = start()
        compose.onNodeWithText(text(R.string.verify_title)).assertExists()
        compose.onNodeWithText(home).assertDoesNotExist()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.VerifyEmail)
    }

    // trace: M2-342 AUTH-06.6
    // A start with an expired token can draw the home before the new token says that the email is not verified.
    @Test
    fun anEmailThatTurnsOutNotVerifiedLeavesTheHomeForTheVerifyStep() {
        session.signedIn = true
        val viewModel = start()
        compose.onNodeWithText(home).assertExists()
        email.isVerified = false
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.verify_title)).assertExists()
        compose.onNodeWithText(home).assertDoesNotExist()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.VerifyEmail)
    }

    @Test
    fun aMissingNameShowsTheNameStep() {
        session.signedIn = true
        name.isSaved = false
        val viewModel = start()
        compose.onNodeWithText(text(R.string.gate_name_title)).assertExists()
        compose.onNodeWithText(home).assertDoesNotExist()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.EnterName)
    }

    @Test
    fun aRemovalNoticeShowsBeforeTheHome() {
        session.signedIn = true
        notices.notice = HouseholdNotice.Removed("Home")
        val viewModel = start()
        compose.onNodeWithText(text(R.string.gate_notice_removed)).assertExists()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Notice(HouseholdNotice.Removed("Home")))
    }

    /** M1-186: the notice dialog's button acknowledges the notice, and the start goes on. */
    @Test
    fun theNoticeStepsButtonAcknowledgesTheNotice() {
        session.signedIn = true
        notices.notice = HouseholdNotice.HouseholdDeleted("Home")
        val viewModel = start()
        compose.onNodeWithText(text(R.string.gate_notice_deleted)).assertExists()
        compose.onNodeWithText(text(R.string.gate_notice_ok)).assertHasClickAction().performClick()
        compose.waitForIdle()
        notices.notice shouldBe null
        compose.onNodeWithText(home).assertExists()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
    }

    // trace: M2-156 HH-06.7
    // A second tap on the first dialog's OK, while it leaves the screen, is not an OK of the notice the first raised.
    @Test
    fun aDoubleTapOnOkLeavesTheNoticeTheFirstTapRaised() {
        session.signedIn = true
        val deleted = HouseholdNotice.HouseholdDeleted("Home")
        notices.notice = HouseholdNotice.Removed("Home")
        notices.next = deleted
        start()
        val removalsOk =
            hasText(text(R.string.gate_notice_ok)) and
                hasAnyAncestor(hasAnyDescendant(hasText(text(R.string.gate_notice_removed))))
        compose.mainClock.autoAdvance = false
        repeat(2) {
            compose.onNode(removalsOk).performClick()
            compose.mainClock.advanceTimeByFrame()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        notices.notice shouldBe deleted
        compose.onNodeWithText(text(R.string.gate_notice_deleted)).assertExists()
    }

    /** The self-heal's writes outlive the start screen: the acknowledgement runs in the application scope. */
    @Test
    fun theAcknowledgementRunsInTheApplicationScope() {
        session.signedIn = true
        val acknowledging = CompletableDeferred<Unit>()
        val viewModel =
            start(
                notices =
                    object : HouseholdNotices {
                        override val held: Flow<HouseholdNotice?> = emptyFlow()

                        override fun pending() = flowOf(HouseholdNotice.Removed(null))

                        override suspend fun acknowledge(notice: HouseholdNotice) = acknowledging.await()

                        override suspend fun recheck(householdRefused: Boolean) = Unit
                    },
            )
        viewModel.acknowledgeNotice(HouseholdNotice.Removed(null))
        val running =
            applicationScope.coroutineContext.job.children
                .single()
        viewModel.viewModelScope.cancel() // the start screen is gone, as when its ViewModel is cleared
        running.isActive shouldBe true
        acknowledging.complete(Unit)
        running.isCompleted shouldBe true
    }

    // trace: M2-117 HH-06.7 HH-06.8
    // Back to the front checks again; a new activity's first onStart asks only once its start was drawn.
    @Test
    fun comingBackToTheFrontAsksTheSelfHealToCheckAgain() {
        val viewModel = start()
        viewModel.foregrounded() // a new activity: nothing before the first frame
        notices.rechecks shouldBe emptyList()
        session.signedIn = true
        compose.waitForIdle()
        notices.rechecks shouldBe listOf(false) // also in a process whose self-heal already ran
        viewModel.foregrounded()
        notices.rechecks shouldBe listOf(false, false)
    }

    @Test
    fun aDeletedHouseholdNoticeShowsItsOwnText() {
        session.signedIn = true
        notices.notice = HouseholdNotice.HouseholdDeleted(null)
        start()
        compose.onNodeWithText(text(R.string.gate_notice_deleted)).assertExists()
        compose.onNodeWithText(text(R.string.gate_notice_removed)).assertDoesNotExist()
    }

    @Test
    fun signedOutIgnoresTheLaterGates() {
        session.signedIn = false
        email.isVerified = false
        name.isSaved = false
        notices.notice = HouseholdNotice.Removed("Home")
        start().uiState.value shouldBe StartUiState.Ready(StartStep.SignIn)
    }

    @Test
    fun theEarliestFailingGateWins() {
        session.signedIn = true
        email.isVerified = false
        name.isSaved = false
        notices.notice = HouseholdNotice.Removed("Home")
        val viewModel = start()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.VerifyEmail)
        email.isVerified = true
        compose.waitForIdle()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.EnterName)
        name.isSaved = true
        compose.waitForIdle()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Notice(HouseholdNotice.Removed("Home")))
        notices.notice = null
        compose.waitForIdle()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
        compose.onNodeWithText(home).assertExists()
    }

    /** R1-01: a failing later gate fails closed at its own step, never at sign-in, and the session stays observed. */
    @Test
    fun aFailingEmailGateStopsAtVerifyEmailNotSignIn() {
        session.signedIn = true
        val viewModel = start(email = { flow { throw IllegalStateException("gate failed") } })
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.VerifyEmail)
    }

    @Test
    fun aFailingNameGateStopsAtTheNameStep() {
        session.signedIn = true
        val viewModel = start(name = { flow { throw IllegalStateException("gate failed") } })
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.EnterName)
    }

    @Test
    fun aFailingNoticeGateDoesNotBlockTheHome() {
        session.signedIn = true
        val viewModel = start(notices = noticesOf(flow { throw IllegalStateException("gate failed") }))
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
    }

    @Test
    fun aFailingUpdateGateDoesNotBlockTheStart() {
        session.signedIn = true
        val viewModel = start(update = { flow { throw IllegalStateException("gate failed") } })
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
    }

    @Test
    fun afterAGateFailureTheSessionIsStillObserved() {
        session.signedIn = true
        var collects = 0
        val flaky =
            EmailVerification {
                flow {
                    check(collects++ != 0) { "first read failed" }
                    emit(true)
                }
            }
        val viewModel = start(email = flaky)
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.VerifyEmail)
        session.signedIn = false
        compose.waitForIdle()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.SignIn)
        session.signedIn = true
        compose.waitForIdle()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
    }

    /** R1-02: signed out must not wait on, or even collect, the later gates (they have no account to read). */
    @Test
    fun signedOutNeverCollectsTheLaterGates() {
        session.signedIn = false
        var collected = false
        val viewModel =
            start(
                email = { flow { collected = true } },
                name = { flow { collected = true } },
                notices = noticesOf(flow { collected = true }),
            )
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.SignIn)
        collected shouldBe false
    }

    @Test
    fun signedOutDoesNotWaitOnALaterGateThatNeverEmits() {
        session.signedIn = false
        val viewModel = start(name = { flow { awaitCancellation() } })
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.SignIn)
    }

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun noticesOf(pending: Flow<HouseholdNotice?>) =
        object : HouseholdNotices {
            override val held: Flow<HouseholdNotice?> = emptyFlow()

            override fun pending() = pending

            override suspend fun acknowledge(notice: HouseholdNotice) = Unit

            override suspend fun recheck(householdRefused: Boolean) = Unit
        }
}

private const val INSTALLED = 27L
