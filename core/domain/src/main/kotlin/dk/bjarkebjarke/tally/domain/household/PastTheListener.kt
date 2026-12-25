package dk.bjarkebjarke.tally.domain.household

/** Whether these facts look like a removal: no own member doc, and the household refused. */
val HouseholdFacts.InHousehold.looksRemoved: Boolean
    get() = !ownMemberDoc && household == HouseholdDoc.Refused

/** A stub, before the fix: the facts as read, whatever [householdIdNow] says. */
@Suppress("UNUSED_PARAMETER") // justified: the stub of the test-first commit ignores it
fun pastTheListener(
    facts: HouseholdFacts.InHousehold,
    householdIdNow: String?,
): HouseholdFacts? = facts
