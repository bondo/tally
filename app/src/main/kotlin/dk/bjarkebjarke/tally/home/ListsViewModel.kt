package dk.bjarkebjarke.tally.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.connectivity.BannerUpdates
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.list.ArchivedLists
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListRows
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListSortStore
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.PinnedLists
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.list.byArchive
import dk.bjarkebjarke.tally.domain.list.hidesEveryList
import dk.bjarkebjarke.tally.domain.list.pinnedFirst
import dk.bjarkebjarke.tally.domain.list.shownBy
import dk.bjarkebjarke.tally.domain.start.EmailVerification
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** What the Lists screen shows (LIST-01): nothing until verified and the overview's first value, then the rows. */
sealed interface ListsUiState {
    data object Loading : ListsUiState

    data class Loaded(
        val rows: List<ListRow>,
        val banner: BannerState = BannerState.None,
        val sort: ListSort = ListSort.LAST_OPENED,
        /** The lists could not be read (M2-152): with no [rows] the screen says so and offers a retry. */
        val failed: Boolean = false,
        /** The type shown (LIST-07). */
        val type: ListTypeFilter = ListTypeFilter.ALL,
        /** No list outside the archive is of [type]; with none outside it, no archived one is either (LIST-07.4). */
        val allHidden: Boolean = false,
        /** The rows are of an earlier read: the lists are not listened to (M3-24.6). */
        val stale: Boolean = false,
        /** Some lists could not be loaded (LIST-01.9): the notice above the rows, if it is to show. */
        val partialNotice: PartialNotice? = null,
        /** The archived lists of [type], in the chosen order (LIST-06.2). */
        val archived: List<ListRow> = emptyList(),
        /** The server has not answered and the phone holds no list: not "no lists" (LIST-01.16). */
        val notOnPhone: Boolean = false,
    ) : ListsUiState
}

/** Who the lists are read for: who is signed in, and whether their email is verified (AUTH-06). */
class ListsAccount
    @Inject
    constructor(
        val me: CurrentMembership,
        val email: EmailVerification,
    )

/** What picks and orders the Lists screen's rows: the phone's times and choices, and my pinned and archived lists. */
class ListViewSources
    @Inject
    constructor(
        val lastOpened: LastOpenedStore,
        val choices: ListSortStore,
        val pins: PinnedLists,
        val archive: ArchivedLists,
    )

/** What the partial-read notice needs beside the lists: a pending household notice and the network (LIST-01.10). */
class PartialNoticeSources
    @Inject
    constructor(
        val notices: HouseholdNotices,
        val connectivity: Connectivity,
    )

/** The Lists screen's state (LIST-01; wireframes 02 and 03). */
@HiltViewModel
class ListsViewModel
    @Inject
    constructor(
        lists: Lists,
        private val viewSources: ListViewSources,
        account: ListsAccount,
        details: HouseholdDetails,
        banners: BannerUpdates,
        private val noticeSources: PartialNoticeSources,
    ) : ViewModel() {
        private val chosen = MutableStateFlow<ListSort?>(null)

        private val chosenType = MutableStateFlow<ListTypeFilter?>(null)

        private val retries = MutableStateFlow(0)

        private val retrying = MutableStateFlow(false)

        private val answered = MutableStateFlow(0) // the latest of [retries] whose read has answered

        private var retry: Job? = null

        private var told = 0 // across households, so that no notice passes for one already read out

        val heard = Heard()

        // Counted: the screen behind a notice and the home itself overlap while one replaces the other.
        private val screens = MutableStateFlow(0)

        // Kept a while after the last screen is gone, so a quick return or a rotation detaches nothing. Shown until
        // then: at a start the home reports after the first collect, and with another screen restored over it the
        // lists are read for that while, so Back has rows and sign-out knows what is unsent.
        @OptIn(ExperimentalCoroutinesApi::class)
        private val showing =
            screens
                .map { it > 0 }
                .distinctUntilChanged()
                .transformLatest {
                    if (!it) delay(STOP_TIMEOUT_MS)
                    emit(it)
                }.stateIn(viewModelScope, SharingStarted.Eagerly, true)

        private var lastRead: LastRead? = null

        /**
         * What is kept for [user] while the lists are not listened to: nothing of another user's, and after a change of
         * household only the lists they created.
         */
        private fun readOf(user: CurrentUser?): LastRead? {
            lastRead =
                user?.let {
                    lastRead?.takeIf { read -> read.user == user } ?: LastRead(it, NoticeEpisode { ++told }, lastRead)
                }
            return lastRead
        }

        // A failing check counts as unverified, as at the start gate: errors become state. The answer is kept, so a
        // return to the screen does not wait for it again.
        private val verified =
            account.email
                .verified()
                .catch { emit(false) }
                .stateIn(viewModelScope, SharingStarted.Lazily, null)
                .filterNotNull()

        @OptIn(ExperimentalCoroutinesApi::class)
        val uiState: StateFlow<ListsUiState> =
            combine(retries, verified) { attempt, isVerified -> attempt to isVerified }
                .flatMapLatest { (attempt, verified) ->
                    // The rules refuse an unverified read, and a refused listener says nothing more (M2-233).
                    if (verified) {
                        val view = view(viewSources, chosen, chosenType)
                        val answer = { answered.value = attempt }
                        val sources = Sources(lists, details, showing, answer, noticeSources.notices, ::listsUp)
                        listsState(sources, account.me.current(), ::readOf, banners.updates(), view)
                    } else {
                        flowOf(ListsUiState.Loading)
                    }
                }
                // over the last state: a retried read that hears nothing emits none
                .combine(retrying) { state, busy -> withRetry(state, busy) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ListsUiState.Loading)

        /** A list is on the screen, shown or hidden by the type filter. */
        private fun listsUp(): Boolean {
            val state = uiState.value as? ListsUiState.Loaded ?: return false
            return state.rows.isNotEmpty() || state.archived.isNotEmpty() || state.allHidden
        }

        private fun withRetry(
            state: ListsUiState,
            busy: Boolean,
        ): ListsUiState {
            val notice = (state as? ListsUiState.Loaded)?.partialNotice ?: return state
            return state.copy(partialNotice = PartialNotice(lastRead?.episode?.told ?: notice.told, busy))
        }

        /** A Lists screen shows, or one of them no longer does (M3-24.6). */
        fun shown(shown: Boolean) {
            screens.update { if (shown) it + 1 else it - 1 }
        }

        /** The list [id] was deleted on this phone, on its own screen: the kept rows drop it at once. */
        fun deletedHere(id: String) {
            lastRead?.overview?.update { read ->
                val left = read?.lists?.filterNot { list -> list.id == id }
                // half read with nothing left is not "no lists" (LIST-01.13)
                read?.copy(lists = left?.takeUnless { read.partial && it.isEmpty() })
            }
        }

        /**
         * Reads the lists again after a failed read: a failed listener says nothing more (M2-152). The notice's button
         * is off until that read has answered, for 1 s at least and 10 s at most; without a network 1 s (LIST-01.10).
         */
        fun retry() {
            retry?.cancel()
            // only a notice already up is read out again: one this read brings up is new
            val showing = lastRead?.episode?.takeIf { it.told != null }
            retrying.value = true
            val attempt = retries.value + 1
            retries.value = attempt
            retry =
                viewModelScope.launch {
                    val online = noticeSources.connectivity.isOnline()
                    withTimeoutOrNull(RETRY_MAX_MS) {
                        delay(RETRY_MIN_MS)
                        if (online) answered.first { it >= attempt }
                    }
                    showing?.retryEnded()
                    retrying.value = false
                }
        }

        /** The user chose [sort] (LIST-01.6): kept on the device. */
        fun sortBy(sort: ListSort) {
            chosen.value = sort // at once, also when it cannot be saved
            viewModelScope.launch { viewSources.choices.save(sort) }
        }

        /** The user chose which type to show (LIST-07.1): kept on the device. */
        fun showType(filter: ListTypeFilter) {
            chosenType.value = filter // at once, also when it cannot be saved
            viewModelScope.launch { viewSources.choices.saveShownType(filter) }
        }

        /** A list of [kind] was just created: a filter that hides it is turned off (LIST-07.5). */
        fun listCreated(kind: ListKind) {
            viewModelScope.launch {
                val filter = chosenType.value ?: viewSources.choices.shownType().first()
                if (!filter.shows(kind)) showType(ListTypeFilter.ALL)
            }
        }
    }

private const val STOP_TIMEOUT_MS = 5_000L
private const val RETRY_MIN_MS = 1_000L
private const val RETRY_MAX_MS = 10_000L

/** How long a Lists screen with no list to show waits for the server before it says so (LIST-01.16). */
private const val NOT_ON_PHONE_WAIT_MS = 3_000L

/**
 * What picks and orders the rows: the last-opened times (epoch ms by list id), the [pinned] and [archived] lists, the
 * [sort] and the [type] shown.
 */
private data class View(
    val opened: Map<String, Long>,
    val pinned: Set<String>,
    val archived: Set<String>,
    val sort: ListSort,
    val type: ListTypeFilter,
)

/** The stored choices, or those made on this screen since: they apply at once, also when they are not saved. */
private fun view(
    sources: ListViewSources,
    sort: Flow<ListSort?>,
    type: Flow<ListTypeFilter?>,
): Flow<View> {
    val store = sources.choices
    val chosen =
        combine(store.choice(), sort, store.shownType(), type) { kept, now, keptType, nowType ->
            (now ?: kept) to (nowType ?: keptType)
        }
    return combine(
        sources.lastOpened.times(),
        sources.pins.pinned(),
        sources.archive.archived(),
        chosen,
    ) { opened, pinned, archived, (order, shown) ->
        View(opened, pinned, archived, order, shown)
    }
}

/** The overview as last read, null lists when the read failed; [stale] once they are not listened to. */
private data class Overview(
    val lists: List<TallyList>?,
    val stale: Boolean = false,
    val partial: Boolean = false,
    val checking: Boolean = false,
    /** A live read's answer, not the phone's copy of a read still under way (LIST-01.10). */
    val answered: Boolean = false,
)

/** The last read, member names and notice [episode] for [user]. */
private class LastRead(
    val user: CurrentUser,
    val episode: NoticeEpisode,
    before: LastRead? = null,
) {
    val overview: MutableStateFlow<Overview?> =
        MutableStateFlow(
            before?.takeIf { it.user.uid == user.uid }?.overview?.value?.let { kept ->
                // another household's failed read says nothing about this one's
                kept.copy(lists = kept.lists?.filter { it.createdBy == user.uid }, partial = false)
            },
        )
    var names: Map<String, String> = emptyMap()

    /** The server has answered about [user]'s lists, so an empty read later on means there are none (LIST-01.16). */
    var serverAnswered = false

    /** The short wait for that answer is over (LIST-01.16). */
    var waited = false

    /** Whether [read] holds no list and the server has not said that there is none. */
    fun notOnPhone(read: Overview): Boolean = !serverAnswered && read.lists?.isEmpty() == true
}

/** What the rows are read from, the overview and the household's members only while [showing] (M3-24.6). */
private class Sources(
    private val lists: Lists,
    private val details: HouseholdDetails,
    private val showing: Flow<Boolean>,
    private val answered: () -> Unit,
    private val notices: HouseholdNotices,
    private val listsUp: () -> Boolean,
) {
    /** Whether a household notice is pending, at each change; one that comes and goes blocks [last]'s episode too. */
    fun pending(last: LastRead): Flow<Unit> = notices.held.map { if (it != null) last.episode.block() }

    /** Read as it stands: the overview that ends the check can arrive before [pending] has the check's notice. */
    suspend fun isPending(): Boolean = notices.held.first() != null

    fun answer() = answered()

    /** While not shown: what [last] holds, or null when there is nothing. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun overview(last: LastRead): Flow<Overview?> =
        showing.flatMapLatest { shown ->
            if (shown) {
                live(last)
            } else {
                // an empty read that has not had its wait keeps what is on the screen (LIST-01.16)
                last.overview
                    .filterNot { it != null && !last.waited && !listsUp() && last.notOnPhone(it) }
                    .map { it?.copy(stale = true, answered = false) }
            }
        }

    /**
     * The overview as the lists tell it. While no list is on the screen, one with no list and no answer yet is held
     * back for [NOT_ON_PHONE_WAIT_MS], so that a normal start does not flash the message; a read that stays silent is
     * one of no list by then (LIST-01.16), unless an earlier one left lists or a failure.
     * Rows that are gone go at once.
     */
    private fun live(last: LastRead): Flow<Overview> =
        channelFlow {
            val kept = last.overview.value
            var held = Overview(emptyList()).takeIf { kept == null || kept.lists?.isEmpty() == true }
            launch {
                if (!last.waited) delay(NOT_ON_PHONE_WAIT_MS)
                last.waited = true
                held?.let {
                    last.overview.value = it
                    send(it)
                }
            }
            lists.overview().collect { read ->
                val now =
                    Overview(
                        read?.lists,
                        partial = read?.partial == true,
                        checking = read?.checking == true,
                        answered = read?.answered != false,
                    )
                if (read != null && read.answered && !read.partial) last.serverAnswered = true
                last.overview.value = now
                if (!last.waited && !listsUp() && last.notOnPhone(now)) {
                    held = now
                } else {
                    held = null
                    send(now)
                }
            }
        }

    /** The names by uid; while not shown, those it had. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun names(last: LastRead): Flow<Map<String, String>> {
        val hid = last.user.householdId ?: return flowOf(emptyMap())
        return showing
            .flatMapLatest { shown -> if (shown) details.members(hid) else emptyFlow() }
            .map { members -> members.orEmpty().associate { it.uid to it.displayName }.also { last.names = it } }
            .onStart { emit(last.names) } // rows at once (offline, no cached members); names fill in
    }
}

/**
 * Nothing until the first values of the overview and the [view] (signed out: nothing); the view waits for the pins and
 * the archive too, so rows do not jump at every start. Then the rows of [ListRows], again at every change of the lists,
 * the household's members, who is signed in, the [view] or the banner (offline, or changes waiting).
 * While the lists are not listened to (M3-24.6), the rows of the last read, still ordered by the [view].
 */
@OptIn(ExperimentalCoroutinesApi::class)
private fun listsState(
    sources: Sources,
    me: Flow<CurrentUser?>,
    readOf: (CurrentUser?) -> LastRead?,
    banner: Flow<BannerState>,
    view: Flow<View>,
): Flow<ListsUiState> =
    me.flatMapLatest { user ->
        val last = readOf(user)
        if (user == null || last == null) {
            flowOf(ListsUiState.Loading)
        } else {
            // No banner until the first report (SYNC-01).
            val shown = banner.onStart { emit(BannerState.None) }
            val noticed =
                combine(sources.overview(last), sources.pending(last)) { read, _ ->
                    val told = read?.let { last.episode.update(it.partial, it.checking, sources.isPending()) }
                    // after the episode has the answer, so that a retry's end never renumbers a notice it took away
                    if (read?.answered == true) sources.answer()
                    read to told?.let(::PartialNotice)
                }
            combine(noticed, sources.names(last), view, shown) { (read, notice), byUid, picked, bar ->
                if (read == null) {
                    ListsUiState.Loading
                } else {
                    val (current, away) = read.lists.orEmpty().byArchive(picked.archived)

                    fun rows(lists: List<TallyList>) = ListRows.of(lists, picked.opened, user.uid, byUid, picked.sort)
                    // half read with only archived lists is not "no lists" (LIST-01.13)
                    val unread = read.lists == null || (read.partial && current.isEmpty())
                    ListsUiState.Loaded(
                        pinnedFirst(rows(current.shownBy(picked.type)), picked.pinned),
                        bar,
                        picked.sort,
                        failed = unread,
                        type = picked.type,
                        allHidden = allHidden(current, away, picked.type),
                        stale = read.stale,
                        partialNotice = notice.takeUnless { unread },
                        archived = rows(away.shownBy(picked.type)),
                        notOnPhone = last.notOnPhone(read),
                    )
                }
            }
        }
    }

/** With no list left outside the archive it is the archived ones that are of the other type, never "no lists". */
private fun allHidden(
    current: List<TallyList>,
    away: List<TallyList>,
    type: ListTypeFilter,
): Boolean = hidesEveryList(current.takeIf { lists -> lists.any { !it.deleting } } ?: away, type)
