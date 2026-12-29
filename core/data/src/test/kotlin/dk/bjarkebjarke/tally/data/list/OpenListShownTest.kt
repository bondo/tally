package dk.bjarkebjarke.tally.data.list

import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ListCopy
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant

// trace: M2-128.4.2.2.2 SYNC-01.2
// trace: M2-128.4.2 SYNC-02.6

/** What the screen gets of an open list ([shown]), by what the phone's copy tells and how its create stands. */
class OpenListShownTest {
    private val session = FirestoreSession { error("no Firestore here") }
    private val told = mutableListOf<OpenList>()
    private val milk = item("milk")

    private fun item(id: String) = ListItem(id, id, false, null, null, "ann", Instant.EPOCH, Instant.EPOCH, "ann")

    private fun open(vararg items: ListItem) =
        OpenList.Open(
            TallyList("l", ListKind.PLAIN, "Food", "ann", null, Instant.EPOCH, Instant.EPOCH, items.size, 0),
            items.toList(),
        )

    private fun tell(state: OpenList) {
        val items = (state as? OpenList.Open)?.items.orEmpty()
        session.keptLists.seen("l", ListCopy(state, items), session.deniedLists.creates.value["l"]) { false }
    }

    private fun refused() {
        session.deniedLists.createDenied("l")
        session.keptLists.refused("l")
    }

    /** What the screen got in [block], which sends it the copies. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun shownIn(block: suspend (Channel<OpenList>) -> Unit): List<OpenList> {
        val seen = mutableListOf<OpenList>()
        runTest {
            val copies = Channel<OpenList>()
            val screen =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    session
                        .shown("l", copies.receiveAsFlow()) { copy ->
                            told += copy
                            copy.also(::tell)
                        }.collect { seen += it }
                }
            block(copies)
            testScheduler.advanceUntilIdle()
            screen.cancel()
        }
        return seen
    }

    @Test
    fun `a list never refused shows as the copy has it, and nothing before the first`() {
        val states = listOf(OpenList.Loading, open(milk), OpenList.AccessLost)
        assertEquals(emptyList<OpenList>(), shownIn { })
        assertEquals(states, shownIn { copies -> states.forEach { copies.send(it) } })
        assertEquals(states, told)
    }

    @Test
    fun `a refused list opened again shows what is kept before any copy, and each change of it, told of no copy`() {
        tell(open(milk))
        refused()
        val eggs = item("eggs")
        val add = ItemChange.Create("eggs", false)
        val seen = shownIn { session.keptLists.changed("l", 1, add, eggs, unconfirmed = true) }
        assertEquals(listOf(open(milk), open(milk, eggs).copy(unconfirmed = setOf("eggs"))), seen)
        assertEquals(emptyList<OpenList>(), told)
    }

    @Test
    fun `a refused list stays as shown while the copy has none, and tells the copy once`() {
        val seen =
            shownIn { copies ->
                copies.send(open(milk))
                refused()
                copies.send(OpenList.Loading)
                copies.send(OpenList.AccessLost)
                session.keptLists.renamed("l", "Films")
            }
        val renamed = open(milk).run { copy(list = list.copy(name = "Films")) }
        assertEquals(listOf<OpenList>(open(milk), renamed), seen)
        assertEquals(3, told.size)
    }

    @Test
    fun `a list refused for good ends as never saved, whatever the copy says`() {
        refused()
        session.deniedLists.lost("l")
        assertEquals(listOf(OpenList.NeverSaved), shownIn { it.send(open(milk)) })
    }
}
