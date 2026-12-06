package dk.bjarkebjarke.tally.domain.account

import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.session.SignOut

/**
 * How a run of [DeleteAccount] ended: its [result], and whether it [wrote], that is sent a write, so the server may
 * have changed even when the write was refused or failed. A run that wrote nothing changed nothing (M1-32.4's marker).
 */
data class DeleteAccountRun(
    val result: DeleteAccountResult,
    val wrote: Boolean,
)

/** "Delete account" (AUTH-04); M1-32.2 writes it test-first. */
class DeleteAccount(
    val connectivity: Connectivity,
    val start: HouseholdStart,
    val households: Households,
    val deletion: AccountDeletion,
    val reauthentication: Reauthentication,
    val signOut: SignOut,
) {
    /** The deletion after [signIn]; also the way to go on after a run that ended in anything but Deleted. */
    suspend operator fun invoke(signIn: RecentSignIn): DeleteAccountRun {
        reauthentication.signIn(signIn)
        error("M1-32.2: not written yet")
    }
}
