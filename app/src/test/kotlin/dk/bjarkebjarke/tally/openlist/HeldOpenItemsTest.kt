package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.shouldBe
import org.junit.Test
import java.time.Instant

// trace: M2-92 ITEM-05.1

private fun item(
    id: String,
    name: String = id,
) = ListItem(id, name, false, null, null, "sam", Instant.ofEpochSecond(1), Instant.EPOCH, "sam")

private fun loaded(vararg items: ListItem) =
    OpenListUiState.Loaded(
        "L",
        ListKind.PLAIN,
        Progress(0, items.size),
        Sharing.Private,
        items.toList(),
        ItemFilter.ALL,
        false,
    )

private fun OpenListUiState.names() = (this as OpenListUiState.Loaded).rows.map { it.name }

/** M2-94.6: only the order is held while a transition runs; everything else shows at once. */
class HeldOpenItemsTest {
    @Test
    fun withNoTransitionTheLatestShowsAtOnce() {
        val held = HeldOpenItems()
        held.view(loaded(item("a"), item("b")), running = false).names() shouldBe listOf("a", "b")
        held.view(loaded(item("b"), item("a")), running = false).names() shouldBe listOf("b", "a")
    }

    @Test
    fun aReorderWaitsForTheTransitionAndThenShows() {
        val held = HeldOpenItems()
        held.view(loaded(item("a"), item("b")), running = false)
        held.view(loaded(item("a"), item("b")), running = true)
        held.view(loaded(item("b"), item("a")), running = true).names() shouldBe listOf("a", "b")
        held.view(loaded(item("b"), item("a")), running = false).names() shouldBe listOf("b", "a")
    }

    @Test
    fun aRenameShowsAtOnceAnAddedItemShowsLastAndARemovedItemLeaves() {
        val held = HeldOpenItems()
        held.view(loaded(item("a"), item("b")), running = true)
        held.view(loaded(item("c"), item("b", "B2"), item("a")), running = true).names() shouldBe listOf("a", "B2", "c")
        held.view(loaded(item("c"), item("a")), running = true).names() shouldBe listOf("a", "c")
    }

    @Test
    fun goneAndLoadingPassThroughAndDropTheHold() {
        val held = HeldOpenItems()
        held.view(loaded(item("a"), item("b")), running = true)
        held.view(OpenListUiState.Gone, running = true) shouldBe OpenListUiState.Gone
        held.view(loaded(item("b"), item("a")), running = true).names() shouldBe listOf("b", "a")
    }
}
