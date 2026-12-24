package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.shouldBe
import org.junit.Test

// trace: M2-92 LIST-01.1

private fun row(
    id: String,
    name: String = id,
) = ListRow(id, name, Progress(1, 2), Sharing.Private)

private fun loaded(vararg rows: ListRow) = ListsUiState.Loaded(rows.toList())

private fun ListsUiState.names() = (this as ListsUiState.Loaded).rows.map { it.name }

/** M2-94.3: only the order is held while a transition runs; everything else shows at once. */
class HeldListRowsTest {
    @Test
    fun withNoTransitionTheLatestShowsAtOnce() {
        val held = HeldListRows()
        held.view(loaded(row("a"), row("b")), running = false).names() shouldBe listOf("a", "b")
        held.view(loaded(row("b"), row("a")), running = false).names() shouldBe listOf("b", "a")
    }

    @Test
    fun aReorderWaitsForTheTransitionAndThenShows() {
        val held = HeldListRows()
        held.view(loaded(row("a"), row("b")), running = false)
        held.view(loaded(row("a"), row("b")), running = true)
        held.view(loaded(row("b"), row("a")), running = true).names() shouldBe listOf("a", "b")
        held.view(loaded(row("b"), row("a")), running = false).names() shouldBe listOf("b", "a")
    }

    @Test
    fun aRenameShowsAtOnceAnAddedRowShowsLastAndARemovedRowLeaves() {
        val held = HeldListRows()
        held.view(loaded(row("a"), row("b")), running = true)
        held.view(loaded(row("c"), row("b", "B2"), row("a")), running = true).names() shouldBe listOf("a", "B2", "c")
        held.view(loaded(row("c"), row("a")), running = true).names() shouldBe listOf("a", "c")
    }

    @Test
    fun loadingPassesThroughAndDropsTheHold() {
        val held = HeldListRows()
        held.view(loaded(row("a"), row("b")), running = true)
        held.view(ListsUiState.Loading, running = true) shouldBe ListsUiState.Loading
        held.view(loaded(row("b"), row("a")), running = true).names() shouldBe listOf("b", "a")
    }

    // trace: M3-24.6 LIST-01.1
    @Test
    fun rowsOfAnEarlierReadDoNotSetTheOrderATransitionHolds() {
        val held = HeldListRows()
        held.view(loaded(row("a"), row("b")).copy(stale = true), running = true).names() shouldBe listOf("a", "b")
        held.view(loaded(row("b"), row("a")), running = true).names() shouldBe listOf("b", "a")
        // the fresh order is the one held from here
        held.view(loaded(row("a"), row("b")), running = true).names() shouldBe listOf("b", "a")
    }
}
