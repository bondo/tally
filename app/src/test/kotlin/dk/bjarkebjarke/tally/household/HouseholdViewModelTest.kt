package dk.bjarkebjarke.tally.household

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.InviteResult
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.OpenInvite
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.Revoking
import dk.bjarkebjarke.tally.domain.household.Transfer
import dk.bjarkebjarke.tally.domain.start.UpdateGate
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M1-19.1 HH-01.1 HH-01.2 HH-02.1 HH-02.3 HH-04.1 HH-05.1 SYNC-03.1

/** M1-19.1 (HH-01, HH-02, HH-04): what the household screen's view model shows and does, with fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class HouseholdViewModelTest {
    private val now = 1_000_000_000L
    private val membership = FakeCurrentMembership()
    private val households = FakeHouseholds(membership)
    private val details = FakeHouseholdDetails()
    private val connectivity = FakeConnectivity()
    private val joins = JoinProgress()
    private val rechecks = UpdateRechecks()
    private val viewModel by lazy {
        val phone = PhoneState(SavedStateHandle(), FakeSessionState(true)) { now }
        HouseholdViewModel(membership, households, details, connectivity, AppSignals(joins, rechecks), phone)
            .also { screen.launch { it.uiState.collect {} } } // as the screen does
    }
    private val state get() = viewModel.uiState.value

    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(dispatcher)

    private val screen = CoroutineScope(dispatcher)

    @After
    fun resetDispatcher() {
        screen.cancel()
        Dispatchers.resetMain()
    }

    private fun inHousehold() {
        membership.user = CurrentUser("sam", "h1")
    }

    private fun invite(code: String) = OpenInvite(code, "sam", now + 1000)

    @Test
    fun showsNothingUntilTheUserDocIsReadThenOffersToCreateWhenInNoHousehold() {
        membership.user = null
        state.loaded shouldBe false
        membership.user = CurrentUser("sam", null)
        (state.loaded to state.householdId) shouldBe (true to null)
    }

    @Test
    fun aBadNameCreatesNothingAndShowsTheFieldErrorUntilTypingAndAGoodOneCreatesTheHouseholdTrimmed() {
        for ((name, error) in listOf("   " to NameError.Empty, "x".repeat(51) to NameError.TooLong)) {
            viewModel.nameChanged(name)
            viewModel.create()
            state.nameError shouldBe error
        }
        households.created shouldBe emptyList()
        viewModel.nameChanged("  Vestergade 12 ")
        state.nameError shouldBe null
        viewModel.create()
        households.created shouldBe listOf("Vestergade 12")
        (state.householdId to state.busy) shouldBe ("h1" to false)
    }

    // trace: M2-372.1.2.1
    @Test
    fun anOfflineFailedOrRefusedCreateSaysSoAndKeepsTheName() {
        viewModel.nameChanged("Vestergade 12")
        connectivity.online = false
        viewModel.create()
        households.created shouldBe emptyList()
        state.message shouldBe HouseholdMessage.NeedsConnection
        connectivity.online = true
        for (
        (result, message) in
        listOf(
            Membership.Failed to HouseholdMessage.CreateFailed,
            Membership.NoRoom to HouseholdMessage.OutOfStorage,
            Membership.AlreadyInHousehold to HouseholdMessage.AlreadyInHousehold,
        )
        ) {
            households.createResult = result
            viewModel.create()
            (state.message to state.newName) shouldBe (message to "Vestergade 12")
        }
    }

    @Test
    fun aMemberSeesTheHouseholdNameItsOwnerAndTheMembers() {
        inHousehold()
        val members = listOf(HouseholdMember("sam", "Sam Jensen"), HouseholdMember("anna", "Anna Jensen"))
        details.members.value = members
        state.household shouldBe HouseholdState.Live("Vestergade 12", "sam")
        (state.myUid to state.members) shouldBe ("sam" to members)
    }

    @Test
    fun openingTheScreenReadsTheInvitesAndShowsTheOpenOnesWithTheirDaysLeft() {
        inHousehold()
        val day = 24 * 60 * 60 * 1000L
        details.invites =
            listOf(
                OpenInvite("c1", "sam", now + 6 * day - 1),
                OpenInvite("c2", "anna", now + 1),
                OpenInvite("c3", "sam", now - 1),
            )
        state.invites shouldBe listOf(InviteRow("c1", 6), InviteRow("c2", 1))
    }

    @Test
    fun anInviteReadThatCouldNotBeMadeIsMarkedFailedWithoutAMessageAndRetriedOnRequest() {
        inHousehold()
        details.invites = listOf(invite("c1"))
        connectivity.online = false
        (state.invitesFailed to state.invites) shouldBe (true to emptyList())
        state.message shouldBe null
        connectivity.online = true
        viewModel.retryInvites()
        (state.invitesFailed to state.invites) shouldBe (false to listOf(InviteRow("c1", 1)))
        details.invites = null
        viewModel.retryInvites()
        (state.invitesFailed to state.message) shouldBe (true to null)
    }

    @Test
    fun aNewMemberReadsTheInvitesAgainSoTheUsedInviteLeavesTheList() {
        inHousehold()
        details.members.value = listOf(HouseholdMember("sam", "Sam Jensen"))
        details.invites = listOf(invite("c1"))
        viewModel.retryInvites()
        state.invites shouldBe listOf(InviteRow("c1", 1))
        details.invites = emptyList() // the join batch deleted the single-use invite
        details.members.value = listOf(HouseholdMember("sam", "Sam Jensen"), HouseholdMember("anna", "Anna Jensen"))
        state.invites shouldBe emptyList()
        details.members.value = listOf(HouseholdMember("sam", "Sam Jensen"))
        details.openedFor shouldBe listOf("h1", "h1", "h1", "h1")
    }

    // trace: M2-316
    @Test
    fun aNewOwnerReadsTheInvitesAgainSoNoneStaysThatCannotBeRevoked() {
        inHousehold()
        details.invites = listOf(invite("c1"), OpenInvite("c2", "anna", now + 1000))
        state.invites.map { it.code } shouldBe listOf("c1", "c2")
        details.invites = listOf(invite("c1")) // a plain member lists their own only
        details.household.value = HouseholdState.Live("Vestergade 12", "anna")
        state.invites.map { it.code } shouldBe listOf("c1")
        details.invites = listOf(invite("c1"), OpenInvite("c2", "anna", now + 1000))
        details.household.value = HouseholdState.Live("Vestergade 12", "sam") // and the new owner lists them all
        state.invites.map { it.code } shouldBe listOf("c1", "c2")
    }

    // trace: M2-316
    @Test
    fun aRenameOrARefusalWithTheSameOwnerReadsTheInvitesNoMoreOften() {
        inHousehold()
        viewModel
        details.household.value = HouseholdState.Live("Nygade 1", "sam")
        details.household.value = HouseholdState.Gone
        details.household.value = HouseholdState.Live("Nygade 1", "sam")
        details.openedFor shouldBe listOf("h1")
    }

    @Test
    fun aMemberListWithTheSameMembersReadsTheInvitesNoMoreOften() {
        inHousehold()
        details.members.value = listOf(HouseholdMember("sam", "Sam Jensen"))
        viewModel
        details.members.value = listOf(HouseholdMember("sam", "Sam J."))
        details.members.value = null
        details.members.value = listOf(HouseholdMember("sam", "Sam Jensen"))
        details.openedFor shouldBe listOf("h1")
    }

    @Test
    fun aFailedReadAfterAMemberChangeKeepsTheShownInvitesAndOffersTheRetry() {
        inHousehold()
        details.invites = listOf(invite("c1"))
        viewModel
        details.invites = null
        details.members.value = listOf(HouseholdMember("anna", "Anna Jensen"))
        (state.invitesFailed to state.invites) shouldBe (true to listOf(InviteRow("c1", 1)))
        details.invites = emptyList()
        viewModel.retryInvites()
        (state.invitesFailed to state.invites) shouldBe (false to emptyList())
    }

    @Test
    fun aSlowInviteReadStartedBeforeAJoinDoesNotShowTheUsedInviteAgain() {
        inHousehold()
        details.members.value = listOf(HouseholdMember("sam", "Sam Jensen"))
        details.invites = listOf(invite("c1"))
        val gate = CompletableDeferred<Unit>().also { details.openGate = it }
        viewModel // the opening read has seen c1 and waits
        details.invites = emptyList() // the join batch deleted the single-use invite
        details.members.value = listOf(HouseholdMember("sam", "Sam Jensen"), HouseholdMember("anna", "Anna Jensen"))
        state.invites shouldBe emptyList()
        gate.complete(Unit)
        state.invites shouldBe emptyList()
    }

    @Test
    fun aRetryStillReadingWhenTheHouseholdChangesIsDroppedAndEachReadAsksForItsHousehold() {
        inHousehold()
        connectivity.online = false
        viewModel
        connectivity.online = true
        details.invites = listOf(invite("c1"))
        val gate = CompletableDeferred<Unit>().also { details.openGate = it }
        viewModel.retryInvites()
        details.invites = listOf(invite("c2"))
        membership.user = CurrentUser("sam", "h2")
        gate.complete(Unit)
        (state.householdId to state.invites) shouldBe ("h2" to listOf(InviteRow("c2", 1)))
        details.openedFor shouldBe listOf("h1", "h2")
    }

    @Test
    fun inviteMakesACodeForTheScreenToShareAndListsItAndSaysSoWhenOfflineOrFailed() {
        inHousehold()
        val code = "h1_secret"
        details.invites = listOf(invite(code))
        viewModel.invite()
        households.invitesMade shouldBe listOf("h1")
        (state.shareCode to state.invites) shouldBe (code to listOf(InviteRow(code, 1)))
        viewModel.used(OneOff.ShareCode)
        state.shareCode shouldBe null
        connectivity.online = false
        viewModel.invite()
        state.message shouldBe HouseholdMessage.NeedsConnection
        connectivity.online = true
        households.inviteResult = InviteResult.Failed
        viewModel.invite()
        (state.message to state.shareCode) shouldBe (HouseholdMessage.InviteFailed to null)
    }

    // trace: M2-378 HH-02.4
    // trace: M2-376 HH-02.5
    @Test
    fun onlyARefusedInviteAsksTheUpdateGateToReadAgainAndSaysItWasRefused() {
        var reads = 0
        val gate =
            UpdateGate {
                flow {
                    reads++
                    emit(false)
                }
            }
        val observer = CoroutineScope(dispatcher)
        observer.launch { rechecks.rechecked(gate).updateRequired().collect {} }
        inHousehold()
        connectivity.online = false
        viewModel.invite()
        connectivity.online = true
        for (other in listOf(InviteResult.Failed, InviteResult.LimitReached(1L), InviteResult.Created("h1_secret"))) {
            households.inviteResult = other
            viewModel.invite()
        }
        reads shouldBe 1 // the first read only
        households.inviteResult = InviteResult.Refused
        viewModel.invite()
        reads shouldBe 2
        (state.message to state.busy) shouldBe (HouseholdMessage.InviteRefused to false)
        observer.cancel()
    }

    @Test
    fun aReachedInviteLimitSaysSoWithTheTimeTheWindowEndsAndLaterInvitesClearIt() {
        inHousehold()
        households.inviteResult = InviteResult.LimitReached(1_800_000_000_000L)
        viewModel.invite()
        (state.message to state.inviteLimitResetsAt) shouldBe
            (HouseholdMessage.InviteLimitReached to 1_800_000_000_000L)
        (state.shareCode to state.busy) shouldBe (null to false)
        households.inviteResult = InviteResult.Created("h1_secret")
        viewModel.invite()
        (state.message to state.inviteLimitResetsAt) shouldBe (null to null)
        state.shareCode shouldBe "h1_secret"
        households.inviteResult = InviteResult.LimitReached(1L)
        viewModel.invite()
        connectivity.online = false
        viewModel.invite()
        (state.message to state.inviteLimitResetsAt) shouldBe (HouseholdMessage.NeedsConnection to null)
    }

    @Test
    fun revokeDeletesTheInviteAndKeepsItWithAMessageWhenOfflineOrRefused() {
        inHousehold()
        details.invites = listOf(invite("c1"), invite("c2"))
        state.invites.size shouldBe 2
        connectivity.online = false
        viewModel.revoke("c1")
        details.revoked shouldBe emptyList()
        state.message shouldBe HouseholdMessage.NeedsConnection
        connectivity.online = true
        details.revokeResult = Revoking.Failed
        viewModel.revoke("c1")
        (state.message to state.invites.size) shouldBe (HouseholdMessage.RevokeFailed to 2)
        details.revokeResult = Revoking.Revoked
        viewModel.revoke("c1")
        details.revoked shouldBe listOf("c1", "c1")
        (state.message to state.invites) shouldBe (null to listOf(InviteRow("c2", 1)))
    }

    @Test
    fun aGoneHouseholdIsShownAsGoneAndALeftOneFollowsTheUserDoc() {
        inHousehold()
        details.household.value = HouseholdState.Gone
        state.household shouldBe HouseholdState.Gone
        membership.user = CurrentUser("sam", null)
        (state.householdId to state.household) shouldBe (null to null)
    }

    /** Taps create and has the local write show the household; [commit] is the batch's commit. */
    private fun createUntilCommit(): () -> Unit {
        households.localWriteFirst = true
        households.gate = CompletableDeferred()
        viewModel.nameChanged("Vestergade 12")
        viewModel.create()
        return { households.gate?.complete(Unit) }
    }

    private fun refusedAndOpen(): Flow<HouseholdState> =
        flow {
            emit(HouseholdState.Gone)
            awaitCancellation()
        }

    @Test
    fun aHouseholdRefusedBeforeTheCreateCommitsIsListenedToAgainWhenTheCreateIsDone() {
        details.scripted += refusedAndOpen() // however slow the commit, no timer runs out
        val commit = createUntilCommit()
        state.household shouldBe null // the refusal is not shown while the create is open
        commit()
        details.listens shouldBe 2
        state.household shouldBe HouseholdState.Live("Vestergade 12", "sam")
    }

    @Test
    fun theMembersRefusedBeforeTheCreateCommitsAreListenedToAgainAndShown() {
        val owner = HouseholdMember("sam", "Sam")
        details.scriptedMembers += flowOf(listOf(owner), null) // the local cache, then the refusal
        details.members.value = listOf(owner)
        val commit = createUntilCommit()
        state.members shouldBe listOf(owner) // the refusal is not shown while the create is open
        commit()
        details.memberListens shouldBe 2
        state.members shouldBe listOf(owner)
    }

    @Test
    fun theInvitesReadRefusedBeforeTheCreateCommitsAreReadAgain() {
        details.scriptedInvites += null
        val commit = createUntilCommit()
        state.invitesFailed shouldBe false // the failed read is not shown while the create is open
        commit()
        details.openedFor shouldBe listOf("h1", "h1")
        state.invitesFailed shouldBe false
    }

    /** The join's local write shows the household; [JoinProgress] says the join is open until [done] (#732). */
    private fun joinUntilCommit(): () -> Unit {
        state.loaded // the screen is open (the view model exists) before the join starts
        joins.started()
        inHousehold() // the user doc, written locally by the join
        return { joins.done() }
    }

    @Test
    fun aHouseholdRefusedBeforeTheJoinCommitsIsListenedToAgainWhenTheJoinIsDone() {
        details.scripted += refusedAndOpen()
        val done = joinUntilCommit()
        state.household shouldBe null // the refusal is not shown while the join is open
        done()
        details.listens shouldBe 2
        state.household shouldBe HouseholdState.Live("Vestergade 12", "sam")
    }

    @Test
    fun theMembersRefusedBeforeTheJoinCommitsAreListenedToAgainAndShown() {
        val owner = HouseholdMember("sam", "Sam")
        details.scriptedMembers += flowOf(listOf(owner), null)
        details.members.value = listOf(owner)
        val done = joinUntilCommit()
        state.members shouldBe listOf(owner)
        done()
        details.memberListens shouldBe 2
        state.members shouldBe listOf(owner)
    }

    @Test
    fun theInvitesReadRefusedBeforeTheJoinCommitsAreReadAgain() {
        details.scriptedInvites += null
        val done = joinUntilCommit()
        state.invitesFailed shouldBe false
        done()
        details.openedFor shouldBe listOf("h1", "h1")
        state.invitesFailed shouldBe false
    }

    @Test
    fun aFailedJoinListensToNothingAgain() {
        joins.started()
        joins.done()
        (details.listens + details.memberListens) shouldBe 0
    }

    @Test
    fun aRefusalAfterTheJoinIsDoneIsGoneAtOnce() {
        val done = joinUntilCommit()
        done()
        details.household.value = HouseholdState.Gone
        state.household shouldBe HouseholdState.Gone
        details.listens shouldBe 2
    }

    @Test
    fun aFailedCreateListensToNothingAgain() {
        households.createResult = Membership.Failed
        viewModel.nameChanged("Vestergade 12")
        viewModel.create()
        (details.listens + details.memberListens) shouldBe 0
    }

    @Test
    fun aRefusalLongAfterTheCreateIsGoneAtOnceWithoutListeningAgain() {
        val commit = createUntilCommit()
        commit()
        details.listens shouldBe 2
        details.household.value = HouseholdState.Gone
        state.household shouldBe HouseholdState.Gone
        details.listens shouldBe 2
    }

    @Test
    fun aHouseholdRefusedWhenTheAppOpensWithoutACreateIsGoneAtOnceWithoutListeningAgain() {
        details.scripted += flowOf(HouseholdState.Gone)
        inHousehold()
        dispatcher.scheduler.advanceUntilIdle()
        state.household shouldBe HouseholdState.Gone
        details.listens shouldBe 1
    }

    @Test
    fun aSecondCreateOrInviteWhileTheFirstIsPendingDoesNothing() {
        inHousehold()
        households.gate = CompletableDeferred()
        viewModel.invite()
        viewModel.invite()
        households.invitesMade shouldBe listOf("h1")
        state.busy shouldBe true
        households.gate?.complete(Unit)
        state.busy shouldBe false
        membership.user = CurrentUser("sam", null)
        viewModel.nameChanged("Vestergade 12")
        households.gate = CompletableDeferred()
        viewModel.create()
        viewModel.create()
        households.created shouldBe listOf("Vestergade 12")
        households.gate?.complete(Unit)
    }

    private fun confirmed(what: ManageConfirm) {
        viewModel.ask(what)
        viewModel.confirm()
    }

    @Test
    fun askingOnlyOpensTheConfirmationAndCancelClosesItWithNoCall() {
        inHousehold()
        viewModel.ask(ManageConfirm.Remove("anna", "Anna"))
        state.confirm shouldBe ManageConfirm.Remove("anna", "Anna")
        viewModel.ask(null)
        state.confirm shouldBe null
        viewModel.confirm()
        households.calls shouldBe emptyList()
    }

    @Test
    fun removeAndMakeOwnerCallTheirWriteWithTheTargetAndEachFailureShowsTheMessage() {
        inHousehold()
        households.removeResult = Removal.Removed
        households.transferResult = Transfer.Transferred
        confirmed(ManageConfirm.Remove("anna", "Anna"))
        confirmed(ManageConfirm.MakeOwner("anna", "Anna"))
        households.calls shouldBe listOf("remove h1 anna", "transfer h1 anna")
        (state.message to state.confirm) shouldBe (null to null)
        households.removeResult = Removal.NotRemovable
        confirmed(ManageConfirm.Remove("anna", "Anna"))
        state.message shouldBe HouseholdMessage.ManageFailed
        households.transferResult = Transfer.NotTransferable
        confirmed(ManageConfirm.MakeOwner("anna", "Anna"))
        state.message shouldBe HouseholdMessage.ManageFailed
    }

    @Test
    fun aManageCallNeedsAConnectionAndASecondConfirmWhileItRunsDoesNothing() {
        inHousehold()
        connectivity.online = false
        confirmed(ManageConfirm.Remove("anna", "Anna"))
        households.calls shouldBe emptyList()
        state.message shouldBe HouseholdMessage.NeedsConnection
        connectivity.online = true
        households.gate = CompletableDeferred()
        confirmed(ManageConfirm.Remove("anna", "Anna"))
        confirmed(ManageConfirm.Remove("anna", "Anna"))
        households.calls shouldBe listOf("remove h1 anna")
        state.busy shouldBe true
        households.gate?.complete(Unit)
        state.busy shouldBe false
    }

    @Test
    fun leaveCallsLeaveAndTheUserDocMovesTheScreenToTheCreateForm() {
        inHousehold()
        households.leaveResult = Leaving.Left
        confirmed(ManageConfirm.Leave)
        households.calls shouldBe listOf("leave h1")
        (state.householdId to state.message) shouldBe (null to null)
    }

    @Test
    fun anOwnerWhoLeavesIsToldToTransferFirstAndAFailedLeaveSaysSo() {
        inHousehold()
        households.leaveResult = Leaving.Owner
        confirmed(ManageConfirm.Leave)
        (state.message to state.householdId) shouldBe (HouseholdMessage.TransferFirst to "h1")
        households.leaveResult = Leaving.Failed
        confirmed(ManageConfirm.Leave)
        state.message shouldBe HouseholdMessage.ManageFailed
    }

    @Test
    fun deleteCallsDeleteAndAFailedDeleteShowsTheMessage() {
        inHousehold()
        households.deleteResult = Deletion.Failed
        confirmed(ManageConfirm.Delete)
        (state.message to state.householdId) shouldBe (HouseholdMessage.ManageFailed to "h1")
        households.deleteResult = Deletion.Deleted
        confirmed(ManageConfirm.Delete)
        households.calls shouldBe listOf("delete h1", "delete h1")
        (state.householdId to state.message) shouldBe (null to null)
    }

    // trace: M2-372.1.2
    // trace: M2-372.1.2.1
    @Test
    fun onAFullPhoneEachChangeSaysThatThePhoneIsOutOfStorageAndNothingChanges() {
        inHousehold()
        details.invites = listOf(invite("c1"))
        households.inviteResult = InviteResult.NoRoom
        households.removeResult = Removal.NoRoom
        households.transferResult = Transfer.NoRoom
        households.deleteResult = Deletion.NoRoom
        households.leaveResult = Leaving.NoRoom
        details.revokeResult = Revoking.NoRoom
        val changes =
            listOf(
                { viewModel.invite() },
                { viewModel.revoke("c1") },
                { confirmed(ManageConfirm.Remove("anna", "Anna")) },
                { confirmed(ManageConfirm.MakeOwner("anna", "Anna")) },
                { confirmed(ManageConfirm.Delete) },
                { confirmed(ManageConfirm.Leave) },
            )
        changes.forEach { change ->
            change()
            (state.message to state.busy) shouldBe (HouseholdMessage.OutOfStorage to false)
            viewModel.used(OneOff.Message)
        }
        (state.householdId to state.shareCode) shouldBe ("h1" to null)
        state.invites shouldBe listOf(InviteRow("c1", 1))
    }

    @Test
    fun leaveAndDeleteNeedAConnection() {
        inHousehold()
        connectivity.online = false
        confirmed(ManageConfirm.Leave)
        confirmed(ManageConfirm.Delete)
        households.calls shouldBe emptyList()
        state.message shouldBe HouseholdMessage.NeedsConnection
    }
}
