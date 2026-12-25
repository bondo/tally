package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ChangeLog
import dk.bjarkebjarke.tally.domain.list.LogAnswer
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import kotlinx.coroutines.flow.first
import java.time.ZoneOffset

/*
 * The rest of the contract, a page and the phone: each function is one test, on a new world. A failed expectation
 * throws. Tests that run them name LIST-08.1 to .3 and .6 to .12.
 */

/** An earlier line keeps the name the item had for its writer. */
suspend fun ChangeLogWorld.aRemovedItemKeepsItsName() {
    write(creator, LoggedWhat.Check(true), "Milk")
    write(creator, LoggedWhat.Removal(item("Oat milk")), "Oat milk")
    opened(creator).shows("me Removed Oat milk", "me Checked Milk")
}

suspend fun ChangeLogWorld.olderAddsTwentyAtATime() {
    val count = 2 * ChangeLog.PAGE + PART
    repeat(count) { write(creator, LoggedWhat.Check(true), "i$it") }
    val log = opened(creator)
    val names = (count - 1 downTo 0).map { "me Checked i$it" }
    log.showsAll(names.take(ChangeLog.PAGE))
    val end = log.text()?.end
    expect(end is LogEnd.More) { "end: $end" }
    log.answers(LogAnswer.Read, log.older())
    log.showsAll(names.take(2 * ChangeLog.PAGE))
    log.answers(LogAnswer.Read, log.older())
    log.showsAll(names)
    val last = log.text()?.end
    expect(last is LogEnd.SinceStart) { "end: $last" }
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

suspend fun ChangeLogWorld.offlineWithNothingOnThePhone() {
    share()
    write(creator, LoggedWhat.Check(true), "Milk")
    online(member, false)
    val log = logs(member).open(LIST, ZoneOffset.UTC)
    log.answers(LogAnswer.NothingHeld, log.open())
    expect(log.text() == null) { "lines with nothing held" }
    log.answers(LogAnswer.NothingHeld, log.older())
}

suspend fun ChangeLogWorld.offlineShowsWhatThePhoneHolds() {
    share()
    write(creator, LoggedWhat.Check(true), "Read")
    val logs = logs(member)
    val first = logs.open(LIST, ZoneOffset.UTC)
    first.answers(LogAnswer.Read, first.open())
    online(member, false)
    write(creator, LoggedWhat.Check(true), "Unread")
    val log = logs.open(LIST, ZoneOffset.UTC)
    log.answers(LogAnswer.Gaps, log.open())
    log.shows("$creator Checked Read")
    log.answers(LogAnswer.Gaps, log.older())
    log.shows("$creator Checked Read")
    online(member, true)
    log.answers(LogAnswer.Read, log.open())
    log.shows("$creator Checked Unread", "$creator Checked Read")
}

/** An unsent line follows its change while the log is open; no other line comes or moves. */
suspend fun ChangeLogWorld.anUnsentLineIsSentOrRefused() {
    share()
    write(member, LoggedWhat.Check(true), "Sent before")
    val logs = logs(member)
    opened(member, logs)
    online(member, false)
    val kept = unsent(member, LoggedWhat.Check(true), "Kept")
    val refused = unsent(member, LoggedWhat.Check(true), "Refused")
    val log = logs.open(LIST, ZoneOffset.UTC)
    log.answers(LogAnswer.Gaps, log.open())
    log.shows("me Checked Refused unsent", "me Checked Kept unsent", "me Checked Sent before")
    write(creator, LoggedWhat.Check(true), "Theirs")
    online(member, true)
    refused.refuse()
    log.shows("me Checked Kept unsent", "me Checked Sent before")
    kept.send()
    log.shows("me Checked Kept", "me Checked Sent before")
}

suspend fun ChangeLogWorld.aFailedReadNeverTakesLinesAway() {
    share()
    repeat(ChangeLog.PAGE + 1) { write(creator, LoggedWhat.Check(true), "i$it") }
    failReads(creator, true)
    val log = logs(member).open(LIST, ZoneOffset.UTC)
    log.answers(LogAnswer.Unread, log.open())
    expect(log.text() == null) { "lines of a failed first page" }
    failReads(creator, false)
    log.answers(LogAnswer.Read, log.open())
    val first = (ChangeLog.PAGE downTo 1).map { "$creator Checked i$it" }
    log.showsAll(first)
    failReads(creator, true)
    log.answers(LogAnswer.Unread, log.older())
    log.showsAll(first)
    log.answers(LogAnswer.Unread, log.open())
    log.showsAll(first)
}
