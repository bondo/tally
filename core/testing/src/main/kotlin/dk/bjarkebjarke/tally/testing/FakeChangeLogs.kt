package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ChangeLog
import dk.bjarkebjarke.tally.domain.list.ChangeLogPage
import dk.bjarkebjarke.tally.domain.list.ChangeLogs
import dk.bjarkebjarke.tally.domain.list.LogAnswer
import dk.bjarkebjarke.tally.domain.list.LogEntry
import dk.bjarkebjarke.tally.domain.list.LogLines
import dk.bjarkebjarke.tally.domain.list.LogRange
import dk.bjarkebjarke.tally.domain.list.LogText
import dk.bjarkebjarke.tally.domain.list.LogViewer
import dk.bjarkebjarke.tally.domain.list.LoggedChange
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import dk.bjarkebjarke.tally.domain.list.OpenChangeLog
import dk.bjarkebjarke.tally.domain.list.ReadLog
import dk.bjarkebjarke.tally.domain.list.StepMark
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.time.ZoneId

/**
 * [ChangeLogs] over memory, for every member's phone at once: one list of [creator] with a log for each who writes.
 * Each change is a second after the one before. A phone follows its own log and holds the lines it has read of the
 * others'; offline it knows the list only as it was when it lost the network.
 */
class FakeChangeLogs(
    override val creator: String = "sam",
    override val member: String = "anna",
) : ChangeLogWorld {
    private val server = MutableStateFlow(Server())
    private val clock = Clock()

    /** What the server held when each offline phone lost the network. */
    private val offline = mutableMapOf<String, Server>()
    private val failing = mutableSetOf<String>()

    /** The ids of the entries each phone has read. */
    private val read = mutableMapOf<String, MutableSet<String>>()

    override fun logs(uid: String): ChangeLogs =
        object : ChangeLogs {
            override fun open(
                listId: String,
                zone: ZoneId,
            ): OpenChangeLog = Open(uid, zone)
        }

    override suspend fun share() =
        server.update {
            val now = clock.now()
            it.copy(
                members = mapOf(creator to now, member to now),
                historyFrom = now,
                historyPrivate = it.written.any { written -> written.entry.at != null },
            )
        }

    override suspend fun stopSharing() = server.update { it.copy(members = emptyMap()) }

    override suspend fun leave() = server.update { it.copy(members = it.members - member) }

    override suspend fun comeBack() = server.update { it.copy(members = it.members + (member to clock.now())) }

    /** Nothing to do: a log is read also of a list this version cannot change. */
    override suspend fun readOnly() = Unit

    override suspend fun write(
        uid: String,
        what: LoggedWhat,
        itemName: String?,
        mark: StepMark?,
    ) {
        server.add(uid, LogEntry(clock.id(), clock.now(), what, itemName, mark))
    }

    override suspend fun unsent(
        uid: String,
        what: LoggedWhat,
        itemName: String?,
    ): ChangeLogWorld.Unsent {
        val id = clock.id()
        server.add(uid, LogEntry(id, null, what, itemName, null))
        return object : ChangeLogWorld.Unsent {
            override suspend fun send() = online(uid, true)

            override suspend fun refuse() {
                server.update { state -> state.copy(written = state.written.filter { it.entry.id != id }) }
                online(uid, true)
            }
        }
    }

    override suspend fun online(
        uid: String,
        online: Boolean,
    ) {
        if (!online) {
            offline.getOrPut(uid) { server.value }
            return
        }
        offline -= uid
        // The phone sends what it holds, which gets its time on the server.
        server.update { state ->
            val (unsent, sent) = state.written.partition { it.uid == uid && it.entry.at == null }
            state.copy(written = sent + unsent.map { it.copy(entry = it.entry.copy(at = clock.now())) })
        }
    }

    override suspend fun failReads(
        uid: String,
        fail: Boolean,
    ) {
        if (fail) failing += uid else failing -= uid
    }

    /** The list as [uid]'s phone knows it: offline, as it last saw it, with what it has written since and not sent. */
    private fun seenBy(uid: String): Server {
        val live = server.value
        val seen = offline[uid] ?: return live
        val since = live.written.filter { it.entry.at == null && it !in seen.written }
        return seen.copy(written = seen.written + since)
    }

    private inner class Open(
        private val uid: String,
        private val zone: ZoneId,
    ) : OpenChangeLog {
        private val given = MutableStateFlow<Given?>(null)

        /** What the server held at the last [open] that read: "Show older" pages over the others' of it (H20). */
        private var opened: Server? = null

        override val lines: Flow<LogText?> = combine(given, server) { g, now -> g?.let { text(it, now) } }

        override suspend fun open() = page(before = 0, first = true)

        override suspend fun older() =
            page(
                before =
                    given.value
                        ?.page
                        ?.shown
                        ?.size ?: 0,
                first = false,
            )

        private fun page(
            before: Int,
            first: Boolean,
        ): LogAnswer {
            val state = seenBy(uid)
            // The sharing as it is now: a leave or a new share takes names and lines also from an open log (H19).
            val viewer = LogViewer(uid, creator, state.historyFrom, state.members)
            return when {
                uid != creator && uid !in state.members -> {
                    given.value = null
                    opened = null
                    LogAnswer.ListLost
                }

                uid in offline -> {
                    held(viewer, state, first)
                }

                failing.any { it != uid } -> {
                    LogAnswer.Unread
                }

                else -> {
                    // My own log is followed, the others' are as they were when the log was opened.
                    val others = (opened.takeUnless { first } ?: state).also { opened = it }
                    val written = others.written.filter { it.uid != uid } + state.written.filter { it.uid == uid }
                    give(viewer, state, ChangeLog.page(viewer, readable(viewer, written), before))
                    LogAnswer.Read
                }
            }
        }

        /** Offline: what the phone holds, with more that may be missing. "Show older" changes nothing. */
        private fun held(
            viewer: LogViewer,
            state: Server,
            first: Boolean,
        ): LogAnswer {
            val held = state.written.filter { it.uid == uid || it.entry.id in read[uid].orEmpty() }
            val page = ChangeLog.page(viewer, readable(viewer, held))
            if (page.shown.isEmpty()) return LogAnswer.NothingHeld
            if (first) give(viewer, state, page.copy(older = true))
            return LogAnswer.Gaps
        }

        /** The logs as far as the rules let [viewer] read them (H10); unsent ones are on their writer's phone alone. */
        private fun readable(
            viewer: LogViewer,
            written: List<Written>,
        ): List<ReadLog> =
            written
                .filter { (writer, entry) ->
                    when (val range = viewer.range(writer, until = null)) {
                        LogRange.Whole -> entry.at != null || writer == uid
                        is LogRange.Since -> entry.at?.let { it >= range.from } == true
                        LogRange.None -> false
                    }
                }.groupBy { it.uid }
                .map { (writer, of) -> ReadLog("log-$writer", writer, of.map { it.entry }) }

        private fun give(
            viewer: LogViewer,
            state: Server,
            page: ChangeLogPage,
        ) {
            read.getOrPut(uid) { mutableSetOf() } += page.shown.map { it.entry.id }
            val firstRecord = state.written.mapNotNull { it.entry.at }.minOrNull()
            given.value = Given(viewer, page, state.historyPrivate, firstRecord)
        }

        /** The lines given, with each unsent one as it is now: sent, or gone as it was refused (H22). */
        private fun text(
            given: Given,
            now: Server,
        ): LogText {
            val shown =
                given.page.shown.mapNotNull { change ->
                    if (change.entry.at != null) {
                        change
                    } else {
                        now.written.find { it.entry.id == change.entry.id }?.let { change.copy(entry = it.entry) }
                    }
                }
            val page = given.page.copy(shown = sorted(given.viewer, shown))
            return LogLines.of(page, given.viewer, given.historyPrivate, given.firstRecord, zone)
        }

        private fun sorted(
            viewer: LogViewer,
            shown: List<LoggedChange>,
        ): List<LoggedChange> {
            val logs =
                shown.groupBy { it.logId }.map { (id, changes) ->
                    ReadLog(id, id.removePrefix("log-"), changes.map { it.entry })
                }
            return ChangeLog.merge(viewer, logs)
        }
    }
}

private class Given(
    val viewer: LogViewer,
    val page: ChangeLogPage,
    val historyPrivate: Boolean,
    val firstRecord: Instant?,
)

private data class Written(
    val uid: String,
    val entry: LogEntry,
)

private data class Server(
    val written: List<Written> = emptyList(),
    /** Each current member's `joinedAt`; empty while the list is not shared. */
    val members: Map<String, Instant> = emptyMap(),
    val historyFrom: Instant? = null,
    val historyPrivate: Boolean = false,
)

private fun MutableStateFlow<Server>.add(
    uid: String,
    entry: LogEntry,
) = update { it.copy(written = it.written + Written(uid, entry)) }

private class Clock {
    private var seconds = 0L
    private var ids = 0

    fun now(): Instant = Instant.ofEpochSecond(++seconds)

    fun id() = "e${++ids}"
}
