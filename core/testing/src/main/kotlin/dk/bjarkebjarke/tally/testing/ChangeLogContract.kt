package dk.bjarkebjarke.tally.testing

/** Every test of the contract of the port of the log of changes, by name. */
val changeLogContract: Map<String, suspend ChangeLogWorld.() -> Unit> =
    mapOf(
        "two members' changes come in one order" to { twoMembersChangesComeInOneOrder() },
        "a removed item keeps its name" to { aRemovedItemKeepsItsName() },
        "a member sees nothing from before the share" to { aMemberSeesNothingFromBeforeTheShare() },
        "three checks in a row are one line" to { threeChecksInARowAreOneLine() },
        "one who left is not named, also after coming back" to { oneWhoLeftIsNotNamed() },
        "after a stop and a new share only the creator sees the older ones" to
            { afterStopAndANewShareOnlyTheCreatorSeesTheOlderOnes() },
        "an open log follows a leave and a new share" to { anOpenLogFollowsALeaveAndANewShare() },
        "Show older adds twenty at a time" to { olderAddsTwentyAtATime() },
        "an Undo is a line of its own" to { anUndoIsALineOfItsOwn() },
        "a list without changes says so" to { aListWithoutChangesSaysSo() },
        "a read-only list's log opens" to { aReadOnlyListsLogOpens() },
        "offline with nothing on the phone" to { offlineWithNothingOnThePhone() },
        "offline shows what the phone holds" to { offlineShowsWhatThePhoneHolds() },
        "offline does not know of a stop" to { offlineDoesNotKnowOfAStop() },
        "offline with only what I may no longer see" to { offlineWithOnlyWhatIMayNoLongerSee() },
        "back online, Show older after a first read offline" to { olderAfterAFirstReadOffline() },
        "an unsent line is sent" to { anUnsentLineIsSent() },
        "an unsent line is sent once back online" to { anUnsentLineIsSentOnceBackOnline() },
        "an unsent line is refused" to { anUnsentLineIsRefused() },
        "Show older keeps a line that was sent since the log opened" to { olderKeepsALineSentSinceTheLogOpened() },
        "Show older drops a line that was refused since the log opened" to
            { olderDropsALineRefusedSinceTheLogOpened() },
        "a failed read never takes lines away" to { aFailedReadNeverTakesLinesAway() },
        "a failed read brings no new lines to Show older" to { aFailedReadBringsNoNewLinesToShowOlder() },
        "a failed read of an empty log" to { aFailedReadOfAnEmptyLogIsNoEmptyLog() },
    )
