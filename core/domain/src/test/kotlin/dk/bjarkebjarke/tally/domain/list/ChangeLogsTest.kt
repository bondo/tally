package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.testing.ChangeLogWorld
import dk.bjarkebjarke.tally.testing.FakeChangeLogs
import dk.bjarkebjarke.tally.testing.aFailedReadNeverTakesLinesAway
import dk.bjarkebjarke.tally.testing.aListWithoutChangesSaysSo
import dk.bjarkebjarke.tally.testing.aMemberSeesNothingFromBeforeTheShare
import dk.bjarkebjarke.tally.testing.aReadOnlyListsLogOpens
import dk.bjarkebjarke.tally.testing.aRemovedItemKeepsItsName
import dk.bjarkebjarke.tally.testing.afterStopAndANewShareOnlyTheCreatorSeesTheOlderOnes
import dk.bjarkebjarke.tally.testing.anUnsentLineIsSentOrRefused
import dk.bjarkebjarke.tally.testing.offlineShowsWhatThePhoneHolds
import dk.bjarkebjarke.tally.testing.offlineWithNothingOnThePhone
import dk.bjarkebjarke.tally.testing.olderAddsTwentyAtATime
import dk.bjarkebjarke.tally.testing.oneWhoLeftIsNotNamed
import dk.bjarkebjarke.tally.testing.twoMembersChangesComeInOneOrder
import io.kotest.core.spec.style.FunSpec
import kotlinx.coroutines.test.runTest

// trace: M3-24.4 LIST-08.1 LIST-08.2 LIST-08.3 LIST-08.6 LIST-08.7 LIST-08.8 LIST-08.9 LIST-08.10 LIST-08.11 LIST-08.12

/** The contract of the port of the log of changes on [FakeChangeLogs], which the screen's tests use. */
class ChangeLogsTest :
    FunSpec({
        val contract =
            mapOf<String, suspend ChangeLogWorld.() -> Unit>(
                "two members' changes come in one order" to { twoMembersChangesComeInOneOrder() },
                "a removed item keeps its name" to { aRemovedItemKeepsItsName() },
                "a member sees nothing from before the share" to { aMemberSeesNothingFromBeforeTheShare() },
                "one who left is not named, also after coming back" to { oneWhoLeftIsNotNamed() },
                "after a stop and a new share" to { afterStopAndANewShareOnlyTheCreatorSeesTheOlderOnes() },
                "Show older adds twenty at a time" to { olderAddsTwentyAtATime() },
                "a list without changes says so" to { aListWithoutChangesSaysSo() },
                "a read-only list's log opens" to { aReadOnlyListsLogOpens() },
                "offline with nothing on the phone" to { offlineWithNothingOnThePhone() },
                "offline shows what the phone holds" to { offlineShowsWhatThePhoneHolds() },
                "an unsent line is sent or refused" to { anUnsentLineIsSentOrRefused() },
                "a failed read never takes lines away" to { aFailedReadNeverTakesLinesAway() },
            )
        contract.forEach { (name, case) ->
            test(name) { runTest { FakeChangeLogs().case() } }
        }
    })
