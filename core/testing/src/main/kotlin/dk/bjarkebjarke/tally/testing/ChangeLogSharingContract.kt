package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.LogAnswer
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import java.time.ZoneOffset

/*
 * The contract of the port of the log of changes: each function is one test, on a new world. A failed expectation
 * throws. Tests that run them name LIST-08.1 to .3 and .6 to .12.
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
}

suspend fun ChangeLogWorld.aMemberSeesNothingFromBeforeTheShare() {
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
    opened(member).shows("me Checked Newer")
    opened(creator).shows("$member Checked Newer", "only you", "me Checked Mine", "- Checked Theirs")
}
