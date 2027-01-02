package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.shouldBe
import org.junit.Test

private fun row(
    id: String,
    name: String,
) = ListRow(id, name, Progress(0, 0), Sharing.Private)

// trace: M2-384 ITEM-05.10
class ListNameTest {
    private val lists =
        ListsUiState.Loaded(listOf(row("l1", "Groceries"), row("l2", "Films")), archived = listOf(row("l3", "Xmas")))

    @Test
    fun theNameIsThatOfTheListAskedFor() {
        lists.nameOf("l1") shouldBe "Groceries"
        lists.nameOf("l2") shouldBe "Films"
    }

    @Test
    fun anArchivedListHasItsNameToo() {
        lists.nameOf("l3") shouldBe "Xmas"
    }

    @Test
    fun aListThatIsNotThereHasNoName() {
        lists.nameOf("l4") shouldBe null
        ListsUiState.Loading.nameOf("l1") shouldBe null
    }

    // trace: M2-335.1.1 SYNC-03.1
    @Test
    fun whoAListIsSharedWithIsKnownWhileItsRowIsNotStale() {
        val shared = lists.copy(rows = listOf(row("l1", "Groceries").copy(sharing = Sharing.Shared(null))))
        listOf("l1", "l3", "l4").map(shared::sharingOf) shouldBe listOf(Sharing.Shared(null), Sharing.Private, null)
        shared.copy(stale = true).sharingOf("l1") shouldBe null
        ListsUiState.Loading.sharingOf("l1") shouldBe null
    }
}
