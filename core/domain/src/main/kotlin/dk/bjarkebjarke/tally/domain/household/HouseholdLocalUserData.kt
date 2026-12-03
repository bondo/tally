package dk.bjarkebjarke.tally.domain.household

import dk.bjarkebjarke.tally.domain.session.LocalUserData

/** M1-186, not implemented yet: clears [firestore] only. */
class HouseholdLocalUserData(
    private val firestore: LocalUserData,
    val names: HouseholdNameStore,
    val notices: SelfHealNotices,
) : LocalUserData by firestore
