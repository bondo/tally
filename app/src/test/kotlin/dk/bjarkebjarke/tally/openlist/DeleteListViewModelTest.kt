package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.shown
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-30.3 LIST-04.1 LIST-04.2
// trace: M2-330 LIST-04.3 LIST-04.4 SYNC-03.1

/** M2-30.3 (LIST-04): the confirmation's state and what confirm and cancel do, with a fake. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeleteListViewModelTest {
    private val lists =
        FakeLists("sam", "h1").apply {
            seed(TallyList("l1", ListKind.PLAIN, "Games", "sam", null, Instant.EPOCH, Instant.EPOCH, 30, 0))
            seed(TallyList("l2", ListKind.PLAIN, "Films", "sam", null, Instant.EPOCH, Instant.EPOCH, 1, 0))
        }
    private val scope = TestScope(UnconfinedTestDispatcher())

    private val connectivity = FakeConnectivity()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun model(of: Lists = lists) = DeleteListViewModel(of, connectivity, scope)

    private fun shared(model: DeleteListViewModel) {
        lists.seed(TallyList("s1", ListKind.PLAIN, "Ours", "sam", "h1", Instant.EPOCH, Instant.EPOCH, 2, 0))
        model.open("s1", "Ours", 2, shared = true)
    }

    private suspend fun ids() = lists.shown().map { it.id }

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

    @Test
    fun offlineAPrivateListIsDeletedAllTheSame() =
        runTest {
            connectivity.online = false
            val model = model().apply { open("l1", "Games", 30) }
            model.confirm()
            ids() shouldBe listOf("l2")
            model.ended.value shouldBe null
        }

    @Test
    fun offlineASharedListIsNotAskedToBeDeleted() {
        connectivity.online = false
        var asked = 0
        val counting =
            object : Lists by lists {
                override suspend fun delete(listId: String) = lists.delete(listId).also { asked++ }
            }
        val model = model(counting).also(::shared)
        model.confirm()
        asked shouldBe 0
        model.uiState.value shouldBe null
        ended(model) shouldBe ("s1" to DeleteEnd.NeedsConnection)
    }

    @Test
    fun aSharedListWhoseDeleteLostTheConnectionIsStillThereAndCanBeDeletedAgain() {
        lists.dropsFlag = true
        val model = model().also(::shared)
        model.confirm()
        ended(model) shouldBe ("s1" to DeleteEnd.NeedsConnection)
        lists.all.map { it.id } shouldBe listOf("l1", "l2", "s1")

        lists.dropsFlag = false
        model.open("s1", "Ours", 2, shared = true)
        model.confirm()
        ended(model) shouldBe ("s1" to DeleteEnd.Deleted)
        lists.all.map { it.id } shouldBe listOf("l1", "l2")
    }

    @Test
    fun whatCameOfADeleteIsSaidToTheScreenByWhetherTheListIsStillThere() {
        val ends =
            mapOf(
                ListDeletion.Deleted to DeleteEnd.Deleted,
                ListDeletion.Left to DeleteEnd.Deleted, // the flag is on the server
                ListDeletion.Failed to DeleteEnd.Kept,
                ListDeletion.ReadOnly to DeleteEnd.Kept,
                ListDeletion.NeedsConnection to DeleteEnd.NeedsConnection,
            )
        ends.forEach { (deletion, end) ->
            val model = model(answering { deletion })
            model.open("s1", "Ours", 2, shared = true)
            model.confirm()
            ended(model) shouldBe ("s1" to end)
            model.left("s1") shouldBe false // over
            model.endShown(checkNotNull(model.ended.value))
            model.ended.value shouldBe null
        }
    }

    @Test
    fun aListLeftBeforeItsDeleteEndedIsToldOfNothingAndTheDeleteGoesOn() {
        val answer = CompletableDeferred<ListDeletion>()
        var ended = false
        val model = model(answering { answer.await().also { ended = true } })
        model.open("s1", "Ours", 2, shared = true)
        model.left("s1") shouldBe false
        model.confirm()
        model.closed("l1") // another one
        listOf("l1", "s1", "s1").map(model::left) shouldBe listOf(false, true, false) // left once
        answer.complete(ListDeletion.NeedsConnection)
        ended shouldBe true
        model.ended.value shouldBe null
    }

    @Test
    fun theSameEndASecondTimeIsANewOneAndTheFirstDoesNotTakeItAway() {
        connectivity.online = false
        val model = model().also(::shared)
        model.confirm()
        val first = checkNotNull(model.ended.value)
        model.open("s1", "Ours", 2, shared = true)
        model.confirm()
        model.endShown(first)
        ended(model) shouldBe ("s1" to DeleteEnd.NeedsConnection)
    }

    private fun ended(model: DeleteListViewModel) = model.ended.value?.let { it.listId to it.end }

    private fun answering(delete: suspend () -> ListDeletion): Lists =
        object : Lists by lists {
            override suspend fun delete(listId: String) = delete()
        }
}
