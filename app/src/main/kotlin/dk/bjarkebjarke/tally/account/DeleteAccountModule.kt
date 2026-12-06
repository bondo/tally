package dk.bjarkebjarke.tally.account

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.data.account.FirebaseAccountDeletion
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.account.AccountDeletion
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.Reauthentication
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.session.GoogleCredentials
import dk.bjarkebjarke.tally.domain.session.PasswordAuthentication
import dk.bjarkebjarke.tally.domain.session.SignOut
import javax.inject.Inject

/** The household reads and writes of Delete account's household step (M1-32.2): [start] and [households]. */
class DeleteAccountHousehold
    @Inject
    constructor(
        val start: HouseholdStart,
        val households: Households,
    )

/**
 * Delete account (M1-32.2, AUTH-04) over the graph's bindings: the household reads and writes, the Firebase calls
 * (M1-32.3, on the default app's Auth and the session's Firestore) and the sign-out steps, with the recent sign-in
 * (M1-32.1) over the email sign-in's calls and the picker.
 */
@Module
@InstallIn(SingletonComponent::class)
object DeleteAccountModule {
    @Provides
    fun accountDeletion(session: FirestoreSession): AccountDeletion = FirebaseAccountDeletion(session)

    @Provides
    fun reauthentication(
        passwords: PasswordAuthentication,
        credentials: GoogleCredentials,
        deletion: AccountDeletion,
    ): Reauthentication = Reauthentication(passwords, credentials, deletion)

    @Provides
    fun deleteAccount(
        connectivity: Connectivity,
        household: DeleteAccountHousehold,
        deletion: AccountDeletion,
        reauthentication: Reauthentication,
        signOut: SignOut,
    ): DeleteAccount =
        DeleteAccount(connectivity, household.start, household.households, deletion, reauthentication, signOut)
}
