package dk.bjarkebjarke.tally.data.list

import dk.bjarkebjarke.tally.domain.list.ListDenial
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant

// trace: M2-128.4.2

/** What the screen gets of an open list, by how this phone's create of it stands. */
class ShownStateTest {
    private val list = TallyList("l", ListKind.PLAIN, "Food", "ann", null, Instant.EPOCH, Instant.EPOCH, 0, 0)
    private val states = listOf(OpenList.Open(list, emptyList()), OpenList.Loading, OpenList.AccessLost)

    private fun shown(create: ListDenial?) = states.map { shownState(create, it) }

    @Test
    fun `a list never refused, given back or deleted here shows as it is`() {
        assertEquals(states, shown(null))
        assertEquals(states, shown(ListDenial.Dropped))
    }

    @Test
    fun `a refused list that is sent again does not end, nor go when the copy has none`() =
        assertEquals(listOf(states.first(), null, null), shown(ListDenial.Held))

    @Test
    fun `a list refused for good ends as never saved, whatever the copy says`() =
        assertEquals(List(states.size) { OpenList.NeverSaved }, shown(ListDenial.Lost))
}
