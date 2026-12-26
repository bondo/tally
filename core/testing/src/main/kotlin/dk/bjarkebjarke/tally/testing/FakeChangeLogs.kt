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
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import dk.bjarkebjarke.tally.domain.list.OpenChangeLog
import dk.bjarkebjarke.tally.domain.list.ReadLog
import dk.bjarkebjarke.tally.domain.list.StepMark
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.time.ZoneId

/**
 * [ChangeLogs] over memory, for every member's phone at once: one list of [creator] with a log for each who writes.
 * Each change is a second after the one before. Every phone is online.
 */
class FakeChangeLogs(
    override val creator: String = "sam",
    override val member: String = "anna",
) : ChangeLogWorld {
    private val server = MutableStateFlow(Server())
    private val clock = Clock()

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
                historyPrivate = it.written.isNotEmpty(),
            )
        }

    override suspend fun stopSharing(): Unit = TODO()

    override suspend fun leave(): Unit = TODO()

    override suspend fun comeBack(): Unit = TODO()

    /** Nothing to do: a log is read also of a list this version cannot change. */
    override suspend fun readOnly() = Unit

    override suspend fun write(
        uid: String,
        what: LoggedWhat,
        itemName: String?,
        mark: StepMark?,
    ) {
        val entry = LogEntry(clock.id(), clock.now(), what, itemName, mark)
        server.update { it.copy(written = it.written + Written(uid, entry)) }
    }

    private inner class Open(
        private val uid: String,
        private val zone: ZoneId,
    ) : OpenChangeLog {
        private val given = MutableStateFlow<LogText?>(null)

        /** The lines the pages given so far show. */
        private var shown = 0

        override val lines: Flow<LogText?> = given

        override suspend fun open() = page(before = 0)

        override suspend fun older() = page(before = shown)

        private fun page(before: Int): LogAnswer {
            val state = server.value
            if (uid != creator && uid !in state.members) {
                given.value = null
                return LogAnswer.ListLost
            }
            val viewer = LogViewer(uid, creator, state.historyFrom, state.members)
            val page = ChangeLog.page(viewer, readable(viewer, state), before)
            shown = page.shown.size
            given.value = text(viewer, state, page)
            return LogAnswer.Read
        }

        /** The logs as far as the rules let [viewer] read them (H10). */
        private fun readable(
            viewer: LogViewer,
            state: Server,
        ): List<ReadLog> =
            state.written
                .filter { (writer, entry) ->
                    when (val range = viewer.range(writer, until = null)) {
                        LogRange.Whole -> true
                        is LogRange.Since -> entry.at?.let { it >= range.from } == true
                        LogRange.None -> false
                    }
                }.groupBy { it.uid }
                .map { (writer, of) -> ReadLog("log-$writer", writer, of.map { it.entry }) }

        private fun text(
            viewer: LogViewer,
            state: Server,
            page: ChangeLogPage,
        ): LogText {
            val firstRecord = state.written.mapNotNull { it.entry.at }.minOrNull()
            return LogLines.of(page, viewer, state.historyPrivate, firstRecord, zone)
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
