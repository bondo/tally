package dk.bjarkebjarke.tally.start

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.HOME_WAIT_MS
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.account.DeleteAccountUiState
import dk.bjarkebjarke.tally.account.idleDeleteAccount
import dk.bjarkebjarke.tally.domain.list.FinishedDeletes
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.framestep.stepFrames
import dk.bjarkebjarke.tally.home.HOME_TAG
import dk.bjarkebjarke.tally.home.ListsUiState
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeNameState
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.FakeUpdateGate
import dk.bjarkebjarke.tally.trace.AndroidSectionTracer
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

// trace: M2-21.2 LIST-04.1
// trace: M2-173 LIST-04.1

/**
 * M2-21.2 (PLAN 3.1 Delete list): the start runs the list delete's resume, [Lists.finishDeletes], once per signed-in
 * start and per sign-in, in the application scope and only after the start's value reached the home, so a resume that
 * waits (offline, or hung) never holds the start (#713). The application scope here runs only when a test advances it,
 * unless a test gives its own.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class StartListDeletesTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val applicationScope = TestScope()
    private val session = FakeSessionState()
    private val ann = FakeLists(ANN, HOUSEHOLD)
    private val bo = FakeLists(BO, HOUSEHOLD)
    private var signedIn = ann

    /**
     * The resume of the user signed in at the call, with each call's user in [runs]; [hang] makes it wait forever.
     * [unfinished] is its answer instead, with nothing deleted (offline); [late] answers also after a cancellation.
     */
    private val lists =
        object : Lists by ann {
            override suspend fun finishDeletes(): FinishedDeletes {
                val user = signedIn
                runs += if (user === ann) ANN else BO
                atEntry += composed.lastOrNull()
                try {
                    if (hang) awaitCancellation()
                    late?.let { return withContext(NonCancellable) { it.await() } }
                } catch (cancelled: CancellationException) {
                    ended += if (user === ann) ANN else BO
                    throw cancelled
                }
                return unfinished ?: user.finishDeletes()
            }
        }
    private val runs = mutableListOf<String>()
    private val atEntry = mutableListOf<StartUiState?>()
    private val composed = mutableListOf<StartUiState>() // each start value the root composed, after the composition
    private val ended = mutableListOf<String>()
    private var hang = false
    private var unfinished: FinishedDeletes? = null
    private var late: CompletableDeferred<FinishedDeletes>? = null
    private val offline = FinishedDeletes(emptyMap(), answered = false)
    private var time = Instant.EPOCH
    private val clock =
        object : Clock() {
            override fun instant() = time

            override fun getZone() = ZoneOffset.UTC

            override fun withZone(zone: ZoneId) = this
        }
    private val deletes = StartListDeletes(lists, noPrune(), noneLost(), applicationScope, clock)
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val home = context.getString(R.string.lists_empty_title)

    @After
    fun endTheApplicationScope() {
        applicationScope.cancel()
    }

    private var shownLists by mutableStateOf<ListsUiState>(ListsUiState.Loaded(emptyList()))
    private var activity by mutableIntStateOf(0)

    private fun list(
        id: String,
        createdBy: String,
        sharedWith: String? = null,
        deleting: Boolean = true,
    ) = TallyList(id, ListKind.PLAIN, id, createdBy, sharedWith, Instant.EPOCH, Instant.EPOCH, 0, 0, deleting)

    private fun FakeLists.seedFlagged(owner: String) {
        seed(list("$owner-own", owner))
        seed(list("$owner-shared", OTHER, HOUSEHOLD))
        seed(list("$owner-kept", owner, deleting = false))
    }

    private fun startViewModel(deletes: StartListDeletes = this.deletes): StartViewModel {
        val viewModel =
            StartViewModel(
                FakeUpdateGate(),
                session,
                LaterGates(
                    FakeEmailVerification(),
                    FakeNameState(),
                    FakeHouseholdNotices(),
                    AndroidSectionTracer,
                    idleSignOut(),
                ),
                applicationScope,
                ResumeDeletion(idleDeleteAccount(), FakeAccountProfiles()),
                deletes,
            )
        compose.setContent {
            key(activity) { TallyAppNoOps(viewModel, lists = shownLists) } // a new key: a recreated activity
            val shown = viewModel.uiState.collectAsStateWithLifecycle().value
            SideEffect { composed += shown }
        }
        return viewModel
    }

    @Test
    fun aSignedInStartFinishesTheFlaggedListsAfterItsFirstValue() {
        ann.seedFlagged(ANN)
        session.signedIn = true
        val viewModel = startViewModel()
        compose.onNodeWithText(home).assertExists()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
        runs shouldBe emptyList()
        ann.all.map { it.id } shouldBe listOf("$ANN-own", "$ANN-shared", "$ANN-kept")

        applicationScope.runCurrent()

        runs shouldBe listOf(ANN)
        ann.all.map { it.id } shouldBe listOf("$ANN-kept")
    }

    // trace: M2-46
    @Test
    fun theResumeWaitsForAHomeThatWaitsForItsLists() {
        shownLists = ListsUiState.Loading
        session.signedIn = true
        startViewModel()
        compose.waitForIdle()
        applicationScope.runCurrent()
        compose.onNodeWithTag(HOME_TAG).assertDoesNotExist()
        runs shouldBe emptyList()

        compose.mainClock.advanceTimeBy(2 * HOME_WAIT_MS)
        compose.onNodeWithTag(HOME_TAG).assertExists()
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN)
    }

    // trace: M2-46
    @Test
    fun aRecreatedActivityShowsAHomeAlreadyShownAtOnce() {
        shownLists = ListsUiState.Loading
        session.signedIn = true
        startViewModel()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(2 * HOME_WAIT_MS)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { activity++ }
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.onNodeWithTag(HOME_TAG).assertExists()
    }

    /** Self-review: the resume starts only after the root composed the home, never while the value is computed. */
    @Test
    fun theResumeStartsOnlyAfterTheRootComposedTheHome() {
        session.signedIn = true
        val atOnce = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        try {
            startViewModel(StartListDeletes(lists, noPrune(), noneLost(), atOnce))
            compose.onNodeWithText(home).assertExists()
            compose.waitForIdle()
            runs shouldBe listOf(ANN)
            atEntry shouldBe listOf(StartUiState.Ready(StartStep.Home))
        } finally {
            atOnce.cancel()
        }
    }

    /** R1-01, S1-02: not in the frame that composed the home either, only in the frame after it (#713). */
    @Test
    fun theResumeWaitsForTheFrameAfterTheHome() {
        session.signedIn = true
        val atOnce = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        try {
            compose.mainClock.autoAdvance = false
            startViewModel(StartListDeletes(lists, noPrune(), noneLost(), atOnce))
            compose.mainClock.stepFrames(MAX_FRAMES, { composed.lastOrNull() }) {
                it ==
                    StartUiState.Ready(StartStep.Home)
            }
            composed.last() shouldBe StartUiState.Ready(StartStep.Home)
            runs shouldBe emptyList()

            compose.mainClock.advanceTimeByFrame()
            runs shouldBe listOf(ANN)
        } finally {
            atOnce.cancel()
        }
    }

    @Test
    fun signingOutAndInAgainWhileOpenRunsItAgain() {
        session.signedIn = true
        startViewModel()
        compose.onNodeWithText(home).assertExists()
        applicationScope.runCurrent()
        session.signedIn = false
        compose.onNodeWithText(home).assertDoesNotExist()
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN)

        session.signedIn = true
        compose.onNodeWithText(home).assertExists()
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN, ANN)
    }

    @Test
    fun aResumeThatNeverAnswersDoesNotHoldTheStart() {
        hang = true
        session.signedIn = true
        val viewModel = startViewModel()
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN)
        compose.onNodeWithText(home).assertExists()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.Home)
    }

    @Test
    fun aSignedOutStartRunsNothingUntilTheUserSignsIn() {
        ann.seedFlagged(ANN)
        session.signedIn = false
        val viewModel = startViewModel()
        applicationScope.runCurrent()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.SignIn)
        runs shouldBe emptyList()
        ann.all.size shouldBe 3

        session.signedIn = true
        compose.onNodeWithText(home).assertExists()
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN)
        ann.all.map { it.id } shouldBe listOf("$ANN-kept")
    }

    @Test
    fun itRunsOncePerStartHoweverOftenTheHomeOrANoticeComesBack() {
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        deletes.shown(StartUiState.Ready(StartStep.Home))
        deletes.shown(StartUiState.Ready(StartStep.Notice(HouseholdNotice.Removed("Home"))))
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN)
    }

    @Test
    fun aHouseholdNoticeOverTheHomeRunsItToo() {
        deletes.shown(StartUiState.Ready(StartStep.Notice(HouseholdNotice.Removed("Home"))))
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN)
    }

    @Test
    fun aResumeStillWaitingIsNotStartedASecondTime() {
        hang = true
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN)
        ended shouldBe emptyList()
    }

    @Test
    fun otherSignedInValuesLeaveARunningResumeAlone() {
        hang = true
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        listOf(StartStep.Update, StartStep.VerifyEmail, StartStep.EnterName, StartStep.Home).forEach {
            deletes.shown(StartUiState.Ready(it))
        }
        deletes.shown(StartUiState.Loading)
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN)
        ended shouldBe emptyList()
    }

    @Test
    fun nothingRunsSignedOutNorBeforeTheSignedInGatesPass() {
        listOf(
            StartUiState.Loading,
            StartUiState.FinishDeletion(DeleteAccountUiState(required = true)),
            StartUiState.Ready(StartStep.Update),
            StartUiState.Ready(StartStep.SignIn),
            StartUiState.Ready(StartStep.VerifyEmail),
            StartUiState.Ready(StartStep.EnterName),
        ).forEach { deletes.shown(it) }
        applicationScope.runCurrent()
        runs shouldBe emptyList()
    }

    @Test
    fun theNextUserSignedInAfterASignOutGetsTheirOwnResume() {
        ann.seedFlagged(ANN)
        bo.seedFlagged(BO)
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        deletes.shown(StartUiState.Ready(StartStep.SignIn))
        signedIn = bo
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN, BO)
        ann.all.map { it.id } shouldBe listOf("$ANN-kept")
        bo.all.map { it.id } shouldBe listOf("$BO-kept")
    }

    @Test
    fun aSignOutEndsAResumeStillWaiting() {
        hang = true
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        deletes.shown(StartUiState.Ready(StartStep.SignIn))
        applicationScope.runCurrent()
        ended shouldBe listOf(ANN)

        hang = false
        signedIn = bo
        bo.seedFlagged(BO)
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN, BO)
        bo.all.map { it.id } shouldBe listOf("$BO-kept")
    }

    /** M2-173 (#874): an offline cold start does not use up the process's resume. */
    @Test
    fun aRunTheServerDidNotAnswerRunsAgainAtEachLaterStartUntilOneIsComplete() {
        ann.seedFlagged(ANN)
        unfinished = offline
        repeat(2) {
            deletes.shown(StartUiState.Ready(StartStep.Home))
            applicationScope.runCurrent()
        }
        runs shouldBe listOf(ANN, ANN)
        ann.all.size shouldBe 3

        unfinished = null
        deletes.shown(StartUiState.Ready(StartStep.Notice(HouseholdNotice.Removed("Home"))))
        applicationScope.runCurrent()
        ann.all.map { it.id } shouldBe listOf("$ANN-kept")
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN, ANN, ANN)
    }

    @Test
    fun aRunWithAPassThatStoppedInTheMiddleRunsAgainAtTheNextStart() {
        unfinished = FinishedDeletes(mapOf("a" to ListDeletion.Deleted, "b" to ListDeletion.Left), answered = true)
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        unfinished = null
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN, ANN)
    }

    /** The home shown at [at], and how many runs there were by then. */
    private fun StartListDeletes.runsAt(at: String): Int {
        time = Instant.parse(at)
        shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        return runs.size
    }

    /** A run in which each list of [ids] stopped, those in [waiting] for the day's budget. */
    private fun stopped(
        vararg ids: String,
        waiting: Set<String> = ids.toSet(),
    ) = FinishedDeletes(ids.associateWith { ListDeletion.Left }, answered = true, waiting)

    // trace: M3-12.1.2.2 ITEM-06.10
    // The day of the limits ends at midnight in California: 8:00 in January.
    @Test
    fun aRunThatLeftListsForALaterDayRunsAgainOnThatDayAndNotBefore() {
        unfinished = stopped("a", "b", waiting = setOf("a")) // the other one stopped for more
        deletes.runsAt("2027-01-15T10:00:00Z") shouldBe 1
        unfinished = stopped("a", "b")
        deletes.runsAt("2027-01-15T10:00:00Z") shouldBe 2
        deletes.runsAt("2027-01-16T07:59:59Z") shouldBe 2
        deletes.runsAt("2027-01-16T08:00:00Z") shouldBe 3
        deletes.runsAt("2027-01-17T07:59:59Z") shouldBe 3
        deletes.runsAt("2027-01-15T10:00:00Z") shouldBe 4 // a clock put right does not hold it up
    }

    // trace: M3-12.1.2.2 ITEM-06.10
    // A list deleted while the app is open can be over the budget too, and only the next run finds it.
    @Test
    fun aRunThatFoundNothingRunsAgainOnALaterDayInTheSameProcess() {
        deletes.runsAt("2027-01-15T10:00:00Z") shouldBe 1
        ann.seedFlagged(ANN)
        deletes.runsAt("2027-01-16T07:59:59Z") shouldBe 1
        deletes.runsAt("2027-01-16T08:00:00Z") shouldBe 2
        ann.all.map { it.id } shouldBe listOf("$ANN-kept")
        deletes.runsAt("2027-01-16T08:00:00Z") shouldBe 2
    }

    // trace: M3-12.1.2.2 ITEM-06.10
    @Test
    fun aRunStillWaitingOnALaterDayIsNotStartedASecondTimeAndCountsForTheDayItBegan() {
        val first = CompletableDeferred<FinishedDeletes>()
        late = first
        deletes.runsAt("2027-01-15T10:00:00Z") shouldBe 1
        deletes.runsAt("2027-01-16T10:00:00Z") shouldBe 1
        first.complete(stopped("a"))
        applicationScope.runCurrent()
        runs.size shouldBe 1
        deletes.runsAt("2027-01-16T10:00:00Z") shouldBe 2
    }

    // trace: M3-12.1.2.2 ITEM-06.10
    @Test
    fun aRunThatWaitsForALaterDayDoesNotHoldUpWhoSignsInNextThatDay() {
        unfinished = stopped("a")
        deletes.runsAt("2027-01-15T10:00:00Z") shouldBe 1
        deletes.shown(StartUiState.Ready(StartStep.SignIn))
        signedIn = bo
        deletes.runsAt("2027-01-15T10:00:00Z") shouldBe 2
        deletes.runsAt("2027-01-15T10:00:00Z") shouldBe 2
        runs shouldBe listOf(ANN, BO)
    }

    @Test
    fun afterAnOfflineRunOnlyTheHomeOrANoticeRunsItAgain() {
        unfinished = offline
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        listOf(StartStep.Update, StartStep.VerifyEmail, StartStep.EnterName, StartStep.SignIn).forEach {
            deletes.shown(StartUiState.Ready(it))
        }
        deletes.shown(StartUiState.Loading)
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN)
    }

    /** A run that ends before the call that started it returns must not leave the latch held. */
    @Test
    fun anOfflineRunThatEndsAtOnceAlsoRunsAgain() {
        unfinished = offline
        val atOnce = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        val deletes = StartListDeletes(lists, noPrune(), noneLost(), atOnce)
        repeat(2) { deletes.shown(StartUiState.Ready(StartStep.Home)) }
        runs shouldBe listOf(ANN, ANN)
        atOnce.cancel()
    }

    /** The home stays the same value while the app is in the background, so the root does not hand it on again. */
    @Test
    fun aWarmStartAfterAnOfflineOneRunsItAgainAndNoMoreOnceComplete() {
        ann.seedFlagged(ANN)
        unfinished = offline
        session.signedIn = true
        val viewModel = startViewModel()
        compose.onNodeWithText(home).assertExists()
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN)

        unfinished = null
        repeat(2) {
            viewModel.foregrounded()
            applicationScope.runCurrent()
        }
        runs shouldBe listOf(ANN, ANN)
        ann.all.map { it.id } shouldBe listOf("$ANN-kept")
    }

    /** The activity can start again after the home's value came and before its frame (#713). */
    @Test
    fun anActivityStartBeforeTheHomesFrameRunsNothingYet() {
        session.signedIn = true
        val atOnce = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        try {
            compose.mainClock.autoAdvance = false
            val viewModel = startViewModel(StartListDeletes(lists, noPrune(), noneLost(), atOnce))
            compose.mainClock.stepFrames(MAX_FRAMES, { composed.lastOrNull() }) {
                it ==
                    StartUiState.Ready(StartStep.Home)
            }
            viewModel.foregrounded()
            runs shouldBe emptyList()

            compose.mainClock.advanceTimeByFrame()
            runs shouldBe listOf(ANN)
        } finally {
            atOnce.cancel()
        }
    }

    @Test
    fun anOfflineRunThatEndsAfterASignOutLeavesTheNextUsersRunAlone() {
        val anns = CompletableDeferred<FinishedDeletes>()
        late = anns
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        deletes.shown(StartUiState.Ready(StartStep.SignIn))
        signedIn = bo
        hang = true
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()

        anns.complete(offline)
        applicationScope.runCurrent()
        deletes.shown(StartUiState.Ready(StartStep.Home))
        applicationScope.runCurrent()
        runs shouldBe listOf(ANN, BO)
    }

    @Test
    fun aWarmStartSignedOutRunsNothing() {
        session.signedIn = false
        val viewModel = startViewModel()
        compose.waitForIdle()
        viewModel.uiState.value shouldBe StartUiState.Ready(StartStep.SignIn)
        viewModel.foregrounded()
        applicationScope.runCurrent()
        runs shouldBe emptyList()
    }

    private companion object {
        const val ANN = "ann"
        const val BO = "bo"
        const val OTHER = "other"
        const val HOUSEHOLD = "h1"
        const val MAX_FRAMES = 20
    }
}
