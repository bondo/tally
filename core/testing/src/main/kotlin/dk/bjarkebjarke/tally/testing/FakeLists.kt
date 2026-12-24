package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.list.FinishedDeletes
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListOverview
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.ListsOverview
import dk.bjarkebjarke.tally.domain.list.OverviewReads
import dk.bjarkebjarke.tally.domain.list.QueryRead
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.list.UnsentChanges
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import java.time.Instant

/**
 * [Lists] over memory for [uid] while in [householdId]: the two overview queries are filters over [stored], a write
 * counts as unsent in [unsent] until the test calls [acknowledge], and each write moves `updatedAt` one second on.
 */
class FakeLists(
    private val uid: String,
    householdId: String? = null,
) : Lists {
    private val stored = MutableStateFlow<List<TallyList>>(emptyList())
    private val household = MutableStateFlow(householdId)
    private var tick = 0L
    private val reads = OverviewReads()
    private val serverAnswers = MutableStateFlow(true)
    val unsent = UnsentChanges()

    var householdId: String? by household::value

    /** An [overview] collected while true is refused: it says null once and, as a dead listener, nothing more. */
    var unreadable = false

    /** As [unreadable], for the query of the own lists alone. */
    var ownUnreadable = false

    /** As [unreadable], for the query of the household's lists alone. */
    var householdUnreadable = false

    /** While true the queries answer from the phone's copy, as without a network. */
    var copyOnly: Boolean
        get() = !serverAnswers.value
        set(value) {
            serverAnswers.value = !value
        }

    /** A list as the server holds it, for a test's starting state. */
    fun seed(list: TallyList) {
        stored.value = stored.value + list
    }

    /** Every list as the server holds it, deleting ones included. */
    val all: List<TallyList> get() = stored.value

    /** The server answers every write: no unsent change is left. */
    fun acknowledge() = unsent.report(OVERVIEW, false)

    override fun overview(): Flow<ListsOverview?> =
        flow {
            val ownFailed = unreadable || ownUnreadable
            val householdFailed = unreadable || householdUnreadable

            fun read(
                all: List<TallyList>,
                hid: String?,
                fromServer: Boolean,
            ) = reads.overview(
                QueryRead("own", all.filter { it.createdBy == uid }.takeUnless { ownFailed }, fromServer),
                hid?.let { id ->
                    val shared = all.filter { it.sharedWith == id }.takeUnless { householdFailed }
                    QueryRead("shared/$id", shared, fromServer)
                },
            )

            if (unreadable) {
                emit(read(stored.value, household.value, true))
            } else {
                emitAll(combine(stored, household, serverAnswers, ::read))
            }
        }

    private fun visible(
        all: List<TallyList> = stored.value,
        hid: String? = household.value,
    ): List<TallyList> =
        ListOverview.visible(
            all.filter { it.createdBy == uid },
            if (hid == null) emptyList() else all.filter { it.sharedWith == hid },
        )

    override suspend fun create(
        kind: ListKind,
        name: String,
    ): ListCreation {
        ListValidation.listName(name)?.let { return ListCreation.InvalidName(it) }
        val now = Instant.ofEpochSecond(++tick)
        val id = "list$tick"
        seed(TallyList(id, kind, ListValidation.normalizedListName(name), uid, null, now, now, 0, 0))
        unsent.report(OVERVIEW, true)
        return ListCreation.Created(id)
    }

    override suspend fun rename(
        listId: String,
        name: String,
    ): ListRename {
        val invalid = ListValidation.listName(name)
        val list = visible().firstOrNull { it.id == listId }
        return when {
            invalid != null -> {
                ListRename.InvalidName(invalid)
            }

            list == null -> {
                ListRename.Failed
            }

            !list.editable -> {
                ListRename.ReadOnly
            }

            else -> {
                val renamed =
                    list.copy(name = ListValidation.normalizedListName(name), updatedAt = Instant.ofEpochSecond(++tick))
                stored.value = stored.value.map { if (it.id == listId) renamed else it }
                unsent.report(OVERVIEW, true)
                ListRename.Renamed
            }
        }
    }

    override suspend fun share(listId: String): ListSharing = sharing(listId, share = true)

    override suspend fun stopSharing(listId: String): ListSharing = sharing(listId, share = false)

    /** Sets `sharedWith` of the own list [listId] as `FirestoreLists` does, as if the server answered at once. */
    private fun sharing(
        listId: String,
        share: Boolean,
    ): ListSharing {
        val mine = stored.value.firstOrNull { it.id == listId && it.createdBy == uid && !it.deleting }
        val own = mine?.takeIf { (it.sharedWith == null) == share }
        val to = if (share) household.value else null
        return when {
            mine?.editable == false -> {
                ListSharing.ReadOnly
            }

            own == null || (share && to == null) -> {
                own?.let { ListSharing.NoHousehold } ?: ListSharing.Failed
            }

            else -> {
                val changed = own.copy(sharedWith = to, updatedAt = Instant.ofEpochSecond(++tick))
                stored.value = stored.value.map { if (it.id == listId) changed else it }
                ListSharing.Done
            }
        }
    }

    /** The flag and the whole pass at once, as a phone online whose server answers at once. */
    override suspend fun delete(listId: String): ListDeletion {
        val list = visible().firstOrNull { it.id == listId }
        if (list?.editable == true) stored.value = stored.value.filterNot { it.id == listId }
        return when {
            list == null -> ListDeletion.Failed
            list.editable -> ListDeletion.Deleted
            else -> ListDeletion.ReadOnly
        }
    }

    /** The flagged lists of the two start queries, each finished at once, as a phone online at its start. */
    override suspend fun finishDeletes(): FinishedDeletes {
        val hid = household.value
        val found =
            stored.value.filter {
                it.deleting && (it.createdBy == uid || (hid != null && it.sharedWith == hid))
            }
        stored.value = stored.value - found.toSet()
        return FinishedDeletes(found.associate { it.id to ListDeletion.Deleted }, answered = true)
    }

    private companion object {
        const val OVERVIEW = "overview"
    }
}
