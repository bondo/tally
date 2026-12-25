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
 * Each change is a second after the one before. A phone holds its own log and the lines it has read of the others';
 * offline it knows the list only as it was when it lost the network.
 */
class FakeChangeLogs(
    override val creator: String = "sam",
    override val member: String = "anna",
) : ChangeLogWorld {
    private class Given(
        val viewer: LogViewer,
        val page: ChangeLogPage,
        val historyPrivate: Boolean,
        val firstRecord: Instant?,
    )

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
        add(uid, clock.now(), what, itemName, mark)
    }

    override suspend fun unsent(
        uid: String,
        what: LoggedWhat,
        itemName: String?,
    ): ChangeLogWorld.Unsent {
        val id = add(uid, null, what, itemName)
        return object : ChangeLogWorld.Unsent {
            override suspend fun send() {
                online(uid, true)
                server.update { state ->
                    val (sent, others) = state.written.partition { it.entry.id == id }
                    state.copy(written = others + sent.map { it.copy(entry = it.entry.copy(at = clock.now())) })
                }
            }

            override suspend fun refuse() {
                online(uid, true)
                server.update { state -> state.copy(written = state.written.filter { it.entry.id != id }) }
            }
        }
    }

    override suspend fun online(
        uid: String,
        online: Boolean,
    ) {
        if (online) offline -= uid else offline.getOrPut(uid) { server.value }
    }

    override suspend fun failReads(
        uid: String,
        fail: Boolean,
    ) {
        if (fail) failing += uid else failing -= uid
    }

    private fun add(
        uid: String,
        at: Instant?,
        what: LoggedWhat,
        itemName: String?,
        mark: StepMark? = null,
    ): String {
        val id = clock.id()
        server.update { it.copy(written = it.written + Written(uid, LogEntry(id, at, what, itemName, mark))) }
        return id
    }

    private inner class Open(
        private val uid: String,
        private val zone: ZoneId,
    ) : OpenChangeLog {
        private val given = MutableStateFlow<Given?>(null)

        override val lines: Flow<LogText?> = combine(given, server) { g, state -> g?.let { text(it, state) } }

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
            val live = server.value
            // Offline: the list as this phone last saw it, with what it has written since and not sent.
            val state =
                offline[uid]?.let { seen ->
                    seen.copy(
                        written =
                            seen.written + live.written.filter { it.entry.at == null && it !in seen.written },
                    )
                } ?: live
            val viewer = LogViewer(uid, creator, state.historyFrom, state.members)
            val readable =
                state.written.filter { (writer, entry) ->
                    // An unsent entry is on its writer's phone alone.
                    when (val range = viewer.range(writer, until = null)) {
                        LogRange.Whole -> entry.at != null || writer == uid
                        is LogRange.Since -> entry.at?.let { it >= range.from } == true
                        LogRange.None -> false
                    }
                }
            return when {
                uid != creator && uid !in state.members -> {
                    given.value = null
                    LogAnswer.ListLost
                }

                uid in offline -> {
                    held(viewer, state, readable, first)
                }

                failing.any { it != uid } -> {
                    LogAnswer.Unread
                }

                else -> {
                    give(viewer, state, ChangeLog.page(viewer, logsOf(readable), before))
                    LogAnswer.Read
                }
            }
        }

        /** Offline: what the phone holds, with more that may be missing. */
        private fun held(
            viewer: LogViewer,
            state: Server,
            readable: List<Written>,
            first: Boolean,
        ): LogAnswer {
            val held = readable.filter { it.uid == uid || it.entry.id in read[uid].orEmpty() }
            val page = ChangeLog.page(viewer, logsOf(held))
            if (page.shown.isEmpty()) return LogAnswer.NothingHeld
            if (first) give(viewer, state, page.copy(older = true))
            return LogAnswer.Gaps
        }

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
            state: Server,
        ): LogText {
            val shown =
                given.page.shown.mapNotNull { change ->
                    val entry = change.entry
                    val now = if (entry.at != null) entry else state.written.find { it.entry.id == entry.id }?.entry
                    now?.let { change.copy(entry = it) }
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

private class Clock {
    private var seconds = 0L
    private var ids = 0

    fun now(): Instant = Instant.ofEpochSecond(++seconds)

    fun id() = "e${++ids}"
}

private fun logsOf(written: List<Written>) =
    written.groupBy { it.uid }.map { (uid, of) -> ReadLog("log-$uid", uid, of.map { it.entry }) }
