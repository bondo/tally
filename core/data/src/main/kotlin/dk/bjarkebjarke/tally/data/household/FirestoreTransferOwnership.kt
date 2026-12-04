package dk.bjarkebjarke.tally.data.household

import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import dk.bjarkebjarke.tally.domain.household.Transfer
import dk.bjarkebjarke.tally.domain.household.transferRefusal
import dk.bjarkebjarke.tally.domain.household.writeTries

/**
 * Transfer ownership (PLAN 3.1, M1-31.4) over Firestore, for [FirestoreHouseholds], on [session]'s instance: as the
 * owner of the live household, read from the server, to a member whose member doc the owner reads from the server; one
 * batch updates `ownerUid` and both member docs' `role`.
 */
internal class FirestoreTransferOwnership(
    private val session: FirestoreSession,
    private val names: HouseholdNameStore,
) {
    /** [householdId] handed by its owner [uid] to [newOwner]; the stub refuses as the client should: no batch. */
    suspend fun transfer(
        uid: String,
        householdId: String,
        newOwner: String,
    ): Transfer =
        writeTries(Transfer.Failed) { transferRefusal(householdForWrite(session, names, householdId), uid, newOwner) }
}
