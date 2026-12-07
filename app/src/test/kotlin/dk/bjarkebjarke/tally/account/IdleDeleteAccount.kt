package dk.bjarkebjarke.tally.account

import dk.bjarkebjarke.tally.domain.account.AccountDeletion
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeletionAnswer
import dk.bjarkebjarke.tally.domain.account.DeletionPhone
import dk.bjarkebjarke.tally.domain.account.Reauthentication
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeDeletionMarker
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/** A server with no household and nothing to refuse: for screens that only need a Delete account view model. */
private object NoHouseholdServer :
    HouseholdStart,
    AccountDeletion {
    override fun signedInUid() = "me"

    override suspend fun read(uid: String) = HouseholdFacts.NoHousehold

    override suspend fun clear(uid: String) = true

    override suspend fun deleteOwnMember(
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

    override suspend fun reauthenticateWithGoogle(idToken: String) = DeletionAnswer.Done

    override suspend fun hasOtherMembers(
        uid: String,
        householdId: String,
    ) = false

    override suspend fun deleteUserDoc(uid: String) = true

    override suspend fun deleteAuthUser() = DeletionAnswer.Done
}

/** M1-32.6: a [DeleteAccountViewModel] over [NoHouseholdServer], for the Account route's and host's tests. */
fun idleDeleteAccountViewModel(connectivity: FakeConnectivity = FakeConnectivity()): DeleteAccountViewModel {
    val credentials = FakeGoogleCredentials()
    return DeleteAccountViewModel(
        DeleteAccount(
            connectivity,
            NoHouseholdServer,
            FakeHouseholds(),
            NoHouseholdServer,
            Reauthentication(FakePasswordAuthentication(), credentials, NoHouseholdServer),
            DeletionPhone(
                SignOut(
                    connectivity,
                    FakeLocalUserData(),
                    FakeAuthentication(),
                    credentials,
                    CoroutineScope(SupervisorJob()),
                ),
                FakeDeletionMarker(),
            ),
        ),
        FakeAccountProfiles(AccountProfile("Sam", "sam@example.com", hasPassword = true)),
    )
}
