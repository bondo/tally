package dk.bjarkebjarke.tally.testing

/** Every test of the contract of the port of the log of changes, by name. */
val changeLogContract: Map<String, suspend ChangeLogWorld.() -> Unit> =
    mapOf(
        "two members' changes come in one order" to { twoMembersChangesComeInOneOrder() },
        "a member sees nothing from before the share" to { aMemberSeesNothingFromBeforeTheShare() },
        "three checks in a row are one line" to { threeChecksInARowAreOneLine() },
        "one who left is not named, also after coming back" to { oneWhoLeftIsNotNamed() },
        "after a stop and a new share only the creator sees the older ones" to
            { afterStopAndANewShareOnlyTheCreatorSeesTheOlderOnes() },
        "an open log follows a leave and a new share" to { anOpenLogFollowsALeaveAndANewShare() },
    )
