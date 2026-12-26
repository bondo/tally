package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ChangeLog
import dk.bjarkebjarke.tally.domain.list.LogAnswer
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import dk.bjarkebjarke.tally.domain.list.StepMark

/*
 * The rest of the contract, a page and its lines: each function is one test, on a new world. A failed expectation
 * throws. Tests that run them name LIST-08.2, .4, .6, .10 and .11.
 */

/** An earlier line keeps the name the item had for its writer. */
suspend fun ChangeLogWorld.aRemovedItemKeepsItsName() {
    write(creator, LoggedWhat.Check(true), "Milk")
    write(creator, LoggedWhat.Removal(item("Oat milk")), "Oat milk")
    opened(creator).shows("me Removed Oat milk", "me Checked Milk")
}

suspend fun ChangeLogWorld.olderAddsTwentyAtATime() {
    val count = 2 * ChangeLog.PAGE + PART
    // Ticks and unticks by turns, so that no two lines fold into one (H21).
    repeat(count) { write(creator, LoggedWhat.Check(it % 2 == 0), "i$it") }
    val log = opened(creator)
    val names = (count - 1 downTo 0).map { "me ${ticked(it)} i$it" }
    log.showsAll(names.take(ChangeLog.PAGE))
    val end = log.text()?.end
    expect(end is LogEnd.More) { "end: $end" }
    log.answers(LogAnswer.Read, log.older())
    log.showsAll(names.take(2 * ChangeLog.PAGE))
    log.answers(LogAnswer.Read, log.older())
    log.showsAll(names)
    val last = log.text()?.end
    expect(last is LogEnd.SinceStart && last.date != null) { "end: $last" }
}

suspend fun ChangeLogWorld.anUndoIsALineOfItsOwn() {
    write(creator, LoggedWhat.Check(true), "Milk")
    write(creator, LoggedWhat.Check(false), "Milk", StepMark.Undo)
    opened(creator).shows("me Unchecked Milk Undo", "me Checked Milk")
}

suspend fun ChangeLogWorld.aListWithoutChangesSaysSo() {
    val log = opened(creator)
    log.shows()
    val end = log.text()?.end
    expect(end == LogEnd.SinceStart(null)) { "end: $end" }
}

suspend fun ChangeLogWorld.aReadOnlyListsLogOpens() {
    write(creator, LoggedWhat.Check(true), "Milk")
    readOnly()
    opened(creator).shows("me Checked Milk")
}
