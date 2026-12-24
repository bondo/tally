package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeLists
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

// trace: M2-30.3 LIST-04.1 LIST-04.2

/** M2-30.3 (LIST-04): the confirmation's state and what confirm and cancel do, with a fake. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeleteListViewModelTest {
    private val lists =
        FakeLists("sam").apply {
            seed(TallyList("l1", ListKind.PLAIN, "Games", "sam", null, Instant.EPOCH, Instant.EPOCH, 30, 0))
            seed(TallyList("l2", ListKind.PLAIN, "Films", "sam", null, Instant.EPOCH, Instant.EPOCH, 1, 0))
        }
    private val scope = TestScope(UnconfinedTestDispatcher())

    private fun model() = DeleteListViewModel(lists, scope)

    private suspend fun ids() =
        lists
            .overview()
            .first()!!
            .lists
            .map { it.id }

    @Test
    fun theConfirmationIsClosedUntilOpened() {
        model().uiState.value shouldBe null
    }

    @Test
    fun opensNamingTheListAndItsItemCount() {
        val model = model().apply { open("l1", "Games", 30) }
        model.uiState.value shouldBe DeleteAsk("Games", 30)
    }

    @Test
    fun theAskBelongsToTheListItWasOpenedFor() {
        val model = model().apply { open("l1", "Games", 30) }
        model.isFor("l1") shouldBe true
        model.isFor("l2") shouldBe false
    }

    @Test
    fun confirmDeletesTheListAndCloses() =
        runTest {
            val model = model().apply { open("l1", "Games", 30) }
            model.confirm()
            ids() shouldBe listOf("l2")
            model.uiState.value shouldBe null
        }

    @Test
    fun cancelChangesNothingAndCloses() =
        runTest {
            val model = model().apply { open("l1", "Games", 30) }
            model.cancel()
            model.uiState.value shouldBe null
            ids().toSet() shouldBe setOf("l1", "l2")
        }

    @Test
    fun confirmWhileClosedChangesNothing() =
        runTest {
            model().confirm()
            ids().toSet() shouldBe setOf("l1", "l2")
        }

    @Test
    fun aConfirmAfterOpeningAnotherListDeletesThatList() =
        runTest {
            val model = model().apply { open("l1", "Games", 30) }
            model.open("l2", "Films", 1)
            model.uiState.value shouldBe DeleteAsk("Films", 1)
            model.confirm()
            ids() shouldBe listOf("l1")
        }

    @Test
    fun confirmingTwiceDeletesOnce() =
        runTest {
            val model = model().apply { open("l1", "Games", 30) }
            model.confirm()
            model.confirm()
            ids() shouldBe listOf("l2")
        }
}
