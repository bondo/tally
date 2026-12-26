package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.LogAnswer
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LoggedWhat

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
    log.answers(LogAnswer.Read, log.older())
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

suspend fun ChangeLogWorld.threeChecksInARowAreOneLine() {
    share()
    listOf("Milk", "Eggs", "Bread").forEach { write(member, LoggedWhat.Check(true), it) }
    opened(creator).shows("$member Ticked 3")
}
