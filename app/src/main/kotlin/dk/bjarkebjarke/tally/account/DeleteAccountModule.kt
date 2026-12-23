package dk.bjarkebjarke.tally.account

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.AppDispatchers
import dk.bjarkebjarke.tally.data.account.FirebaseAccountDeletion
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.session.PendingSecondFactor
import dk.bjarkebjarke.tally.domain.account.AccountDeletion
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeletionMarker
import dk.bjarkebjarke.tally.domain.account.DeletionPhone
import dk.bjarkebjarke.tally.domain.account.Reauthentication
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.session.GoogleCredentials
import dk.bjarkebjarke.tally.domain.session.PasswordAuthentication
import dk.bjarkebjarke.tally.domain.session.SignOut
import javax.inject.Inject
import javax.inject.Singleton

/** The household reads and writes of Delete account's household step (M1-32.2): [start] and [households]. */
class DeleteAccountHousehold
    @Inject
    constructor(
        val start: HouseholdStart,
        val households: Households,
    )

/** Delete account (AUTH-04) over the graph: household reads and writes, the Firebase calls (M1-32.3), sign-out. */
@Module
@InstallIn(SingletonComponent::class)
object DeleteAccountModule {
    @Provides
    fun accountDeletion(
        session: FirestoreSession,
        pending: PendingSecondFactor,
    ): AccountDeletion = FirebaseAccountDeletion(session, pending)

    /** One file for the app: the deletion saves it and the sign-out's clear (SessionModule) deletes it. */
    @Provides
    @Singleton
    fun deletionMarker(
        @ApplicationContext context: Context,
        dispatchers: AppDispatchers,
    ): DeletionMarker = PreferencesDeletionMarker(context, dispatchers.io)

    @Provides
    fun deletionPhone(
        signOut: SignOut,
        marker: DeletionMarker,
    ): DeletionPhone = DeletionPhone(signOut, marker)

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
        phone: DeletionPhone,
    ): DeleteAccount =
        DeleteAccount(connectivity, household.start, household.households, deletion, reauthentication, phone)
}
