package dk.bjarkebjarke.tally.testing

/** Every test of the contract of the port of the log of changes, by name. */
val changeLogContract: Map<String, suspend ChangeLogWorld.() -> Unit> =
    mapOf(
        "two members' changes come in one order" to { twoMembersChangesComeInOneOrder() },
        "a removed item keeps its name" to { aRemovedItemKeepsItsName() },
        "a member sees nothing from before the share" to { aMemberSeesNothingFromBeforeTheShare() },
        "one who left is not named, also after coming back" to { oneWhoLeftIsNotNamed() },
        "after a stop and a new share" to { afterStopAndANewShareOnlyTheCreatorSeesTheOlderOnes() },
        "Show older adds twenty at a time" to { olderAddsTwentyAtATime() },
        "an Undo is a line of its own" to { anUndoIsALineOfItsOwn() },
        "a list without changes says so" to { aListWithoutChangesSaysSo() },
        "a read-only list's log opens" to { aReadOnlyListsLogOpens() },
        "offline with nothing on the phone" to { offlineWithNothingOnThePhone() },
        "offline shows what the phone holds" to { offlineShowsWhatThePhoneHolds() },
        "offline does not know of a stop" to { offlineDoesNotKnowOfAStop() },
        "offline with only what I may no longer see" to { offlineWithOnlyWhatIMayNoLongerSee() },
        "an unsent line is sent" to { anUnsentLineIsSent() },
        "an unsent line is refused" to { anUnsentLineIsRefused() },
        "a failed read never takes lines away" to { aFailedReadNeverTakesLinesAway() },
        "a failed read of an empty log" to { aFailedReadOfAnEmptyLogIsNoEmptyLog() },
    )
