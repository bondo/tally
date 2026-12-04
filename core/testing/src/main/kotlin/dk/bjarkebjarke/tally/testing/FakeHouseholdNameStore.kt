package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.household.HouseholdNameCopy
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore

/** The app-private household-name copy in memory (PLAN 3.1 HH-06 household name); [steps] gets "deleteName". */
class FakeHouseholdNameStore(
    var saved: HouseholdNameCopy? = null,
    var deleteFails: Boolean = false,
    val steps: MutableList<String> = mutableListOf(),
) : HouseholdNameStore {
    override suspend fun copy() = saved

    override suspend fun save(copy: HouseholdNameCopy) {
        saved = copy
    }

    /** A failed delete keeps the copy. */
    override suspend fun delete(): Boolean {
        steps += "deleteName"
        if (!deleteFails) saved = null
        return !deleteFails
    }
}
