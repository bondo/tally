package dk.bjarkebjarke.tally.household

import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.Transfer

/** The write [what] asks for on [householdId] (HH-04, HH-06); null when it ended as asked, else the message. */
internal suspend fun Households.manage(
    what: ManageConfirm,
    householdId: String,
): HouseholdMessage? {
    val asked =
        when (what) {
            is ManageConfirm.Remove -> removeMember(householdId, what.uid) == Removal.Removed
            is ManageConfirm.MakeOwner -> transferOwnership(householdId, what.uid) == Transfer.Transferred
        }
    return if (asked) null else HouseholdMessage.ManageFailed
}
