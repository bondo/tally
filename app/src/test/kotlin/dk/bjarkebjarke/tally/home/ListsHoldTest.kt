package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.shouldBe
import org.junit.Test

// trace: M2-92 LIST-01.1

/** M2-92 (bug #956), R2-01: only a re-order waits for a transition; the Lists screen's first rows do not. */
class ListsHoldTest {
    @Test
    fun loadedRowsAreHeldInTheirOrder() {
        ListsUiState.Loaded(listOf(ListRow("a", "Alpha", Progress(1, 2), Sharing.Private))).holdsItsOrder() shouldBe
            true
        ListsUiState.Loaded(emptyList()).holdsItsOrder() shouldBe true
    }

    @Test
    fun loadingIsNotHeldSoTheRowsThatFollowShowAtOnce() {
        ListsUiState.Loading.holdsItsOrder() shouldBe false
    }
}
