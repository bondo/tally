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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-30.3 LIST-04.1 LIST-04.2
// trace: M2-330 LIST-04.3 SYNC-03.1
// trace: M2-330.1.1 LIST-04.1 LIST-04.3 SYNC-03.1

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
        model.open("s1", "Ours", 2)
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
            model.confirm(shared = false)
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
            model().confirm(shared = false)
            ids().toSet() shouldBe setOf("l1", "l2")
        }

    @Test
    fun aConfirmAfterOpeningAnotherListDeletesThatList() =
        runTest {
            val model = model().apply { open("l1", "Games", 30) }
            model.open("l2", "Films", 1)
            model.uiState.value shouldBe DeleteAsk("Films", 1)
            model.confirm(shared = false)
            ids() shouldBe listOf("l1")
        }

    @Test
    fun confirmingTwiceDeletesOnce() =
        runTest {
            val model = model().apply { open("l1", "Games", 30) }
            model.confirm(shared = false)
            model.confirm(shared = false)
            ids() shouldBe listOf("l2")
        }

    @Test
    fun offlineASharedListIsNotAskedToBeDeleted() {
        connectivity.online = false
        var asked = 0
        val model = model(answering { ListDeletion.Deleted.also { asked++ } }).also(::shared)
        model.confirm(shared = true)
        asked shouldBe 0
        model.uiState.value shouldBe null
        ended(model) shouldBe ("s1" to DeleteEnd.NeedsConnection)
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
            model.open("s1", "Ours", 2)
            model.confirm(shared = true)
            ended(model) shouldBe ("s1" to end)
            model.left("s1") shouldBe false // over
            model.endShown(checkNotNull(model.ended.value))
            model.ended.value shouldBe null
        }
    }

    @Test
    fun theEndOfADeleteWhoseListWasLeftOrClosedIsForTheHomeUnlessTheListIsGone() {
        val ends =
            mapOf(
                ListDeletion.NeedsConnection to listOf("s1" to DeleteEnd.NeedsConnection),
                ListDeletion.Failed to listOf("s1" to DeleteEnd.Kept),
                ListDeletion.Deleted to emptyList(),
            )
        listOf<(DeleteListViewModel) -> Unit>({ it.left("s1") shouldBe true }, { it.closed("s1") }).forEach { leave ->
            ends.forEach { (deletion, told) ->
                val answer = CompletableDeferred<ListDeletion>()
                val model = model(answering { answer.await() })
                model.open("s1", "Ours", 2)
                model.left("s1") shouldBe false
                model.confirm(shared = true)
                model.closed("l1") // another one
                leave(model)
                model.left("s1") shouldBe false // once
                away(model) shouldBe emptyList()
                answer.complete(deletion)
                away(model) shouldBe told
                model.ended.value shouldBe null
            }
        }
    }

    /** Waits as state, so a home that comes later, as after a rotation, still finds it. */
    @Test
    fun theEndOfADeleteWhoseListWasLeftWaitsTillTheHomeTakesItOnce() {
        val answers = List(2) { CompletableDeferred<ListDeletion>() }
        val left = answers.iterator()
        val model = model(answering { left.next().await() })
        listOf("s1", "s2").forEach {
            model.open(it, "Ours", 2)
            model.confirm(shared = true)
            model.left(it) shouldBe true
        }
        answers.forEach { it.complete(ListDeletion.NeedsConnection) }
        val (first, second) = model.endedAway.value
        model.takeAway(first) shouldBe true
        model.takeAway(first) shouldBe false
        model.endedAway.value shouldBe listOf(second)
    }

    /** The activity is made anew right as the delete ends: the home of the first one goes before its turn. */
    @Test
    fun theEndOfADeleteWhoseListWasLeftReachesTheNextHomeWhenTheFirstWentBeforeItsTurn() {
        val answer = CompletableDeferred<ListDeletion>()
        val model = model(answering { answer.await() })
        model.open("s1", "Ours", 2)
        model.confirm(shared = true)
        model.left("s1") shouldBe true
        val told = mutableListOf<String>()
        val home = { name: String ->
            scope.backgroundScope.launch(StandardTestDispatcher(scope.testScheduler)) {
                model.endedAway.first { heard: Any -> heard != emptyList<Any>() }
                told += name
            }
        }
        val first = home("first")
        scope.runCurrent()
        answer.complete(ListDeletion.NeedsConnection)
        first.cancel()
        home("next")
        scope.runCurrent()
        told shouldBe listOf("next")
    }

    @Test
    fun aSecondDeleteOfASharedListWhileItsFirstIsSentWaitsForThatOne() {
        val answers = mutableListOf<CompletableDeferred<ListDeletion>>()
        val model = model(answering { CompletableDeferred<ListDeletion>().also(answers::add).await() })
        val again = { shared: Boolean ->
            model.open("s1", "Ours", 2)
            model.confirm(shared)
            model.uiState.value shouldBe null
        }
        again(true)
        again(true)
        answers.size shouldBe 1
        answers.first().complete(ListDeletion.NeedsConnection)
        ended(model) shouldBe ("s1" to DeleteEnd.NeedsConnection)
        away(model) shouldBe emptyList() // its own screen says it
        again(true) // the first is over
        answers.size shouldBe 2
        again(false) // no longer shared: its flag is queued
        answers.size shouldBe 3
        model.left("s1")
        again(true) // opened again
        answers.size shouldBe 4
    }

    @Test
    fun theSameEndASecondTimeIsANewOneAndTheFirstDoesNotTakeItAway() {
        connectivity.online = false
        val model = model().also(::shared)
        model.confirm(shared = true)
        val first = checkNotNull(model.ended.value)
        model.open("s1", "Ours", 2)
        model.confirm(shared = true)
        model.endShown(first)
        ended(model) shouldBe ("s1" to DeleteEnd.NeedsConnection)
        model.closed("s1")
        model.ended.value shouldBe null
    }

    private fun away(model: DeleteListViewModel) = model.endedAway.value.map { it.listId to it.end }

    private fun ended(model: DeleteListViewModel) = model.ended.value?.let { it.listId to it.end }

    private fun answering(delete: suspend () -> ListDeletion): Lists =
        object : Lists by lists {
            override suspend fun delete(listId: String) = delete()
        }
}
