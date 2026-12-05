package dk.bjarkebjarke.tally.household

import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.household.Transfer

/** The write [what] asks for on [householdId] (HH-05, HH-06); null when it ended as asked, else the message. */
internal suspend fun Households.manage(
    what: ManageConfirm,
    householdId: String,
): HouseholdMessage? =
    when (what) {
        ManageConfirm.Leave -> {
            when (leave(householdId)) {
                Leaving.Left -> null
                Leaving.Owner -> HouseholdMessage.TransferFirst
                else -> HouseholdMessage.ManageFailed
            }
        }

        ManageConfirm.Delete -> {
            ended(deleteHousehold(householdId) == Deletion.Deleted)
        }

        is ManageConfirm.Remove -> {
            ended(removeMember(householdId, what.uid) == Removal.Removed)
        }

        is ManageConfirm.MakeOwner -> {
            ended(transferOwnership(householdId, what.uid) == Transfer.Transferred)
        }
    }

private fun ended(asked: Boolean): HouseholdMessage? = if (asked) null else HouseholdMessage.ManageFailed
