package dk.bjarkebjarke.tally.account

import dk.bjarkebjarke.tally.domain.account.AccountDeletion
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeletionAnswer
import dk.bjarkebjarke.tally.domain.account.DeletionMarker
import dk.bjarkebjarke.tally.domain.account.DeletionPhone
import dk.bjarkebjarke.tally.domain.account.OwnLists
import dk.bjarkebjarke.tally.domain.account.Reauthentication
import dk.bjarkebjarke.tally.domain.household.HouseholdDoc
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeDeletionMarker
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeSessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/**
 * A server with no household and nothing to refuse, or, with [ownerWithMembers], one where "me" owns a household that
 * other members stay in: for screens that only need a Delete account view model.
 */
private class NoHouseholdServer(
    private val ownerWithMembers: Boolean = false,
    private var authAnswer: DeletionAnswer = DeletionAnswer.Done,
    private val hold: CompletableDeferred<Unit>? = null,
    private val googleAnswer: DeletionAnswer = DeletionAnswer.Done,
    private val ownLists: OwnLists = OwnLists.Gone,
) : HouseholdStart,
    AccountDeletion {
    override fun signedInUid() = "me"

    override suspend fun read(uid: String): HouseholdFacts {
        hold?.await()
        return if (ownerWithMembers) {
            HouseholdFacts.InHousehold("home", true, HouseholdDoc.Live(uid))
        } else {
            HouseholdFacts.NoHousehold
        }
    }

    override suspend fun clear(uid: String) = true

    override suspend fun deleteOwnMember(
        uid: String,
        householdId: String,
    ) = true

    override suspend fun deleteOwnInvites(
        uid: String,
        householdId: String,
    ) = true

    override suspend fun deleteRemovedMarkers(
        uid: String,
        householdId: String,
    ) = true

    override suspend fun cleanUpDeleted(
        uid: String,
        householdId: String,
    ) = true

    override suspend fun unshareOwnLists(
        uid: String,
        householdId: String,
    ) = true

    override suspend fun reauthenticateWithGoogle(idToken: String) = googleAnswer

    override suspend fun hasOtherMembers(
        uid: String,
        householdId: String,
    ) = ownerWithMembers

    override suspend fun anonymiseOwnItems(
        uid: String,
        householdId: String,
    ) = true

    override suspend fun deleteOwnLists(uid: String) = ownLists

    override suspend fun deleteUserDoc(uid: String) = true

    /** The first call answers [authAnswer], every later one Done (a recent sign-in, then the run again). */
    override suspend fun deleteAuthUser(): DeletionAnswer = authAnswer.also { authAnswer = DeletionAnswer.Done }
}

/**
 * What [NoHouseholdServer] answers: an owner with other members, the first Auth delete's answer, a held read, how the
 * own lists' delete ends.
 */
class IdleServer(
    val ownerWithMembers: Boolean = false,
    val authAnswer: DeletionAnswer = DeletionAnswer.Done,
    val hold: CompletableDeferred<Unit>? = null,
    val ownLists: OwnLists = OwnLists.Gone,
)

/** A [DeleteAccount] over [NoHouseholdServer] and [marker], for the screens and the start that only need one. */
fun idleDeleteAccount(
    connectivity: FakeConnectivity = FakeConnectivity(),
    answers: IdleServer = IdleServer(),
    marker: DeletionMarker = FakeDeletionMarker(),
    reauthAnswer: PasswordAnswer = PasswordAnswer.Done,
): DeleteAccount {
    val google = if (reauthAnswer == PasswordAnswer.Done) DeletionAnswer.Done else DeletionAnswer.SecondFactorRequired
    val server = NoHouseholdServer(answers.ownerWithMembers, answers.authAnswer, answers.hold, google, answers.ownLists)
    val credentials = FakeGoogleCredentials()
    return DeleteAccount(
        connectivity,
        server,
        FakeHouseholds(),
        server,
        Reauthentication(
            FakePasswordAuthentication().apply { reauthenticateAnswer = reauthAnswer },
            credentials,
            server,
        ),
        DeletionPhone(
            SignOut(
                connectivity,
                FakeLocalUserData(),
                FakeAuthentication(),
                credentials,
                CoroutineScope(SupervisorJob()),
            ),
            marker,
        ),
    )
}

/** M1-32.6: a [DeleteAccountViewModel] over [idleDeleteAccount], for the Account route's and host's tests. */
fun idleDeleteAccountViewModel(
    connectivity: FakeConnectivity = FakeConnectivity(),
    ownerWithMembers: Boolean = false,
    reauthAnswer: PasswordAnswer = PasswordAnswer.Done,
): DeleteAccountViewModel =
    DeleteAccountViewModel(
        idleDeleteAccount(connectivity, IdleServer(ownerWithMembers), reauthAnswer = reauthAnswer),
        FakeAccountProfiles(AccountProfile("Sam", "sam@example.com", hasPassword = true)),
        FakeSessionState(),
    )
