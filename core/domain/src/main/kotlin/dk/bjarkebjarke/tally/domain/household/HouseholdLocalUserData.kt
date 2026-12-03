package dk.bjarkebjarke.tally.domain.household

import dk.bjarkebjarke.tally.domain.session.LocalUserData
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * The app's [LocalUserData] (M1-186): [firestore]'s cache and write queue, and with them the household-name copy in
 * [names] and the self-heal's notice in [notices], so no household name and no notice outlive a sign-out on the phone
 * or in the process (PLAN 3.1 HH-06 household name: step 3 of the M1-14 sign-out, next to `clearPersistence`). The
 * sign-out, the signed-out cleanup (Firebase signing out by itself) and M1-32 after the Auth user is deleted all clear
 * through it.
 */
class HouseholdLocalUserData(
    private val firestore: LocalUserData,
    private val names: HouseholdNameStore,
    private val notices: SelfHealNotices,
) : LocalUserData by firestore {
    /**
     * Firestore's clear, then the copy's deletion, then [SelfHealNotices.forget]: the copy goes after the terminate
     * that ends the reads saving it, and also when Firestore's clear failed. False when either delete failed, which
     * fails the sign-out as a failed `clearPersistence` does. Once started it finishes, also for a cancelled caller.
     */
    override suspend fun clear(): Boolean =
        withContext(NonCancellable) {
            val cleared = firestore.clear()
            val deleted = names.delete()
            notices.forget()
            cleared && deleted
        }
}
