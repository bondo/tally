package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.LogAnswer
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import java.time.ZoneOffset

/*
 * The contract of the port of the log of changes: each function is one test, on a new world. A failed expectation
 * throws. Tests that run them name LIST-08.1 to .3, .5, .7 and .8.
 */

suspend fun ChangeLogWorld.twoMembersChangesComeInOneOrder() {
    share()
    write(creator, LoggedWhat.Add(item("Milk")), "Milk")
    write(member, LoggedWhat.Check(true), "Milk")
    write(creator, LoggedWhat.ListRenamed("Food", "Shopping"), null)
    write(member, LoggedWhat.Edit(item("Milk").fields, item("Oat milk").fields), "Milk")
    val log = opened(member)
    log.shows(
        "me Renamed Milk>Oat milk",
        "$creator ListRenamed Food>Shopping",
        "me Checked Milk",
        "$creator Added Milk",
    )
    // What others write while the log is open shows when it is opened again (H20), not with "Show older".
    write(creator, LoggedWhat.Check(false), "Milk")
    log.answers(LogAnswer.Read, log.older())
    log.shows(
        "me Renamed Milk>Oat milk",
        "$creator ListRenamed Food>Shopping",
        "me Checked Milk",
        "$creator Added Milk",
    )
    log.answers(LogAnswer.Read, log.open())
    log.shows(
        "$creator Unchecked Milk",
        "me Renamed Milk>Oat milk",
        "$creator ListRenamed Food>Shopping",
        "me Checked Milk",
        "$creator Added Milk",
    )
}

suspend fun ChangeLogWorld.aMemberSeesNothingFromBeforeTheShare() {
    val lost = logs(member).open(LIST, ZoneOffset.UTC)
    lost.answers(LogAnswer.ListLost, lost.open())
    expect(lost.text() == null) { "lines of a lost list" }
    write(creator, LoggedWhat.Check(true), "Old")
    share()
    write(creator, LoggedWhat.Check(true), "New")
    val log = opened(member)
    log.shows("$creator Checked New")
    val end = log.text()?.end
    expect(end is LogEnd.SinceShare) { "end: $end" }
    val mine = opened(creator)
    mine.shows("me Checked New", "only you", "me Checked Old")
}

suspend fun ChangeLogWorld.threeChecksInARowAreOneLine() {
    share()
    listOf("Milk", "Eggs", "Bread").forEach { write(member, LoggedWhat.Check(true), it) }
    opened(creator).shows("$member Ticked Checked Bread, Checked Eggs, Checked Milk")
    // Nothing was recorded before the share, so the log says where it starts, not "since the share" (LIST-08.7).
    val end = opened(member).text()?.end
    expect(end is LogEnd.SinceStart) { "end: $end" }
}

suspend fun ChangeLogWorld.oneWhoLeftIsNotNamed() {
    share()
    write(member, LoggedWhat.Check(true), "Before")
    leave()
    opened(creator).shows("- Checked Before")
    comeBack()
    write(member, LoggedWhat.Check(true), "After")
    opened(creator).shows("$member Checked After", "- Checked Before")
    opened(member).shows("me Checked After", "- Checked Before")
}

suspend fun ChangeLogWorld.afterStopAndANewShareOnlyTheCreatorSeesTheOlderOnes() {
    share()
    write(member, LoggedWhat.Check(true), "Theirs")
    write(creator, LoggedWhat.Check(true), "Mine")
    stopSharing()
    val closed = logs(member).open(LIST, ZoneOffset.UTC)
    closed.answers(LogAnswer.ListLost, closed.open())
    expect(closed.text() == null) { "lines of a lost list" }
    opened(creator).shows("me Checked Mine", "- Checked Theirs")
    share()
    write(member, LoggedWhat.Check(true), "Newer")
    val anew = opened(member)
    anew.shows("me Checked Newer")
    val end = anew.text()?.end
    expect(end is LogEnd.SinceShare) { "end: $end" }
    opened(creator).shows("$member Checked Newer", "only you", "me Checked Mine", "- Checked Theirs")
}

suspend fun ChangeLogWorld.anOpenLogFollowsALeaveAndANewShare() {
    share()
    write(member, LoggedWhat.Check(true), "Theirs")
    val mine = opened(creator)
    val theirs = opened(member)
    leave()
    mine.answers(LogAnswer.Read, mine.older())
    mine.shows("- Checked Theirs")
    theirs.answers(LogAnswer.ListLost, theirs.older())
    expect(theirs.text() == null) { "lines of a lost list" }
    comeBack()
    val again = opened(member)
    stopSharing()
    share()
    again.answers(LogAnswer.Read, again.older())
    again.shows()
}
