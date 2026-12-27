package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ChangeLog
import dk.bjarkebjarke.tally.domain.list.LogAnswer
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import java.time.ZoneOffset

/*
 * The contract offline and when a read fails (H20, H22): each function is one test, on a new world.
 */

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
    repeat(ChangeLog.PAGE + 1) { write(creator, LoggedWhat.Check(it % 2 == 0), "i$it") }
    val logs = logs(member)
    val first = opened(member, logs)
    first.answers(LogAnswer.Read, first.older())
    online(member, false)
    write(creator, LoggedWhat.Check(true), "Unread")
    val log = logs.open(LIST, ZoneOffset.UTC)
    log.answers(LogAnswer.Gaps, log.open())
    val held = (ChangeLog.PAGE downTo 0).map { "$creator ${ticked(it)} i$it" }
    log.showsAll(held)
    expect(log.text()?.end is LogEnd.More) { "offline, the log does not end with more" }
    log.answers(LogAnswer.Gaps, log.older())
    log.showsAll(held)
    online(member, true)
    log.answers(LogAnswer.Read, log.open())
    log.showsAll(listOf("$creator Checked Unread") + held.take(ChangeLog.PAGE - 1))
}

/** What the phone holds is what it showed last: it cannot know of a stop since. */
suspend fun ChangeLogWorld.offlineDoesNotKnowOfAStop() {
    share()
    write(creator, LoggedWhat.Check(true), "Read")
    val logs = logs(member)
    opened(member, logs)
    online(member, false)
    stopSharing()
    val log = logs.open(LIST, ZoneOffset.UTC)
    log.answers(LogAnswer.Gaps, log.open())
    log.shows("$creator Checked Read")
    online(member, true)
    log.answers(LogAnswer.ListLost, log.open())
}

/** My changes from before a new share are none of the log I may see: nothing to show is nothing held. */
suspend fun ChangeLogWorld.offlineWithOnlyWhatIMayNoLongerSee() {
    share()
    write(member, LoggedWhat.Check(true), "Mine")
    stopSharing()
    share()
    val logs = logs(member)
    opened(member, logs)
    online(member, false)
    val log = logs.open(LIST, ZoneOffset.UTC)
    log.answers(LogAnswer.NothingHeld, log.open())
    expect(log.text() == null) { "lines with nothing held" }
}

/** "Show older" on a log that was only ever read offline reads it, and the line shown stays. */
suspend fun ChangeLogWorld.olderAfterAFirstReadOffline() {
    share()
    write(creator, LoggedWhat.Check(true), "Read")
    val logs = logs(member)
    opened(member, logs)
    online(member, false)
    val log = logs.open(LIST, ZoneOffset.UTC)
    log.answers(LogAnswer.Gaps, log.open())
    online(member, true)
    log.answers(LogAnswer.Read, log.older())
    log.shows("$creator Checked Read")
}

/** "Show older" goes on from the last read that worked, not from one that failed. */
suspend fun ChangeLogWorld.aFailedReadBringsNoNewLinesToShowOlder() {
    share()
    write(creator, LoggedWhat.Check(true), "Read")
    val log = opened(member)
    write(creator, LoggedWhat.Check(true), "Unread")
    failReads(creator, true)
    log.answers(LogAnswer.Unread, log.open())
    failReads(creator, false)
    log.answers(LogAnswer.Read, log.older())
    log.shows("$creator Checked Read")
}

/** A log with nothing in it still has to be read: the page never says then that there are no changes. */
suspend fun ChangeLogWorld.aFailedReadOfAnEmptyLogIsNoEmptyLog() {
    share()
    // A log with no line in it: there is something to read, and nothing to show.
    write(creator, LoggedWhat.Move, "Milk")
    failReads(creator, true)
    val log = logs(member).open(LIST, ZoneOffset.UTC)
    log.answers(LogAnswer.Unread, log.open())
    expect(log.text() == null) { "lines of a failed first page" }
}

suspend fun ChangeLogWorld.aFailedReadNeverTakesLinesAway() {
    share()
    repeat(ChangeLog.PAGE + 1) { write(creator, LoggedWhat.Check(it % 2 == 0), "i$it") }
    failReads(creator, true)
    val log = logs(member).open(LIST, ZoneOffset.UTC)
    log.answers(LogAnswer.Unread, log.open())
    expect(log.text() == null) { "lines of a failed first page" }
    failReads(creator, false)
    log.answers(LogAnswer.Read, log.open())
    val first = (ChangeLog.PAGE downTo 1).map { "$creator ${ticked(it)} i$it" }
    log.showsAll(first)
    failReads(creator, true)
    log.answers(LogAnswer.Unread, log.older())
    log.showsAll(first)
    log.answers(LogAnswer.Unread, log.open())
    log.showsAll(first)
}
