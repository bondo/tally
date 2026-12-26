package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.LogAnswer
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import dk.bjarkebjarke.tally.domain.list.OpenChangeLog
import java.time.ZoneOffset

/*
 * The contract of my unsent changes while the log is open (H22): each function is one test, on a new world.
 */

suspend fun ChangeLogWorld.olderKeepsALineSentSinceTheLogOpened() {
    val (log, change) = openedThenOffline()
    change.send()
    log.answers(LogAnswer.Read, log.older())
    log.shows("me Checked New", "$creator Checked Read")
}

suspend fun ChangeLogWorld.olderDropsALineRefusedSinceTheLogOpened() {
    val (log, change) = openedThenOffline()
    change.refuse()
    log.answers(LogAnswer.Read, log.older())
    log.shows("$creator Checked Read")
}

/** A log read online, then read again offline with a change of mine that is not sent. */
private suspend fun ChangeLogWorld.openedThenOffline(): Pair<OpenChangeLog, ChangeLogWorld.Unsent> {
    share()
    write(creator, LoggedWhat.Check(true), "Read")
    val log = opened(member)
    online(member, false)
    val change = unsent(member, LoggedWhat.Check(true), "New")
    log.answers(LogAnswer.Gaps, log.open())
    log.shows("not sent", "me Checked New unsent", "$creator Checked Read")
    return log to change
}

/** An unsent line gets its time and moves under its day while the log is open; no other line comes. */
suspend fun ChangeLogWorld.anUnsentLineIsSent() {
    val (log, change) = withAnUnsentLine()
    change.send()
    log.shows("me Checked New", "me Checked Sent before")
}

/** The phone sends what it holds as soon as it is online. */
suspend fun ChangeLogWorld.anUnsentLineIsSentOnceBackOnline() {
    val (log, _) = withAnUnsentLine()
    online(member, true)
    log.shows("me Checked New", "me Checked Sent before")
}

suspend fun ChangeLogWorld.anUnsentLineIsRefused() {
    val (log, change) = withAnUnsentLine()
    change.refuse()
    log.shows("me Checked Sent before")
}

private suspend fun ChangeLogWorld.withAnUnsentLine(): Pair<OpenChangeLog, ChangeLogWorld.Unsent> {
    share()
    write(member, LoggedWhat.Check(true), "Sent before")
    val logs = logs(member)
    opened(member, logs)
    online(member, false)
    val change = unsent(member, LoggedWhat.Check(true), "New")
    val log = logs.open(LIST, ZoneOffset.UTC)
    log.answers(LogAnswer.Gaps, log.open())
    log.shows("not sent", "me Checked New unsent", "me Checked Sent before")
    write(creator, LoggedWhat.Check(true), "Theirs")
    return log to change
}
