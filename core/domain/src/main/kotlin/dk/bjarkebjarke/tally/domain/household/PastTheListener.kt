package dk.bjarkebjarke.tally.domain.household

/** Whether these facts look like a removal: no own member doc, and the household refused. */
val HouseholdFacts.InHousehold.looksRemoved: Boolean
    get() = !ownMemberDoc && household == HouseholdDoc.Refused

/**
 * What [facts] say once `users/{uid}` has been read past any listener, [householdIdNow] being its household then
 * (M2-299): a `get()` can be answered by a listener that has not heard of the other phone's clear. Facts that look
 * like a removal stand only while it is still theirs; with none there is no household, and with another one (a change
 * between the reads, or one the listener has not heard of either) there is no answer. Other facts stay as they are.
 */
fun pastTheListener(
    facts: HouseholdFacts.InHousehold,
    householdIdNow: String?,
): HouseholdFacts? =
    when {
        !facts.looksRemoved || householdIdNow == facts.householdId -> facts
        householdIdNow == null -> HouseholdFacts.NoHousehold
        else -> null
    }
