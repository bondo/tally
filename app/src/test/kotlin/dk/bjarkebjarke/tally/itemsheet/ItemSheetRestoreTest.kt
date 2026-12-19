package dk.bjarkebjarke.tally.itemsheet

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.testing.FakeItems
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-65 ITEM-02.1

/** M2-65: the item sheet comes back after the death of the process, from the saved state of the one that died. */
@OptIn(ExperimentalCoroutinesApi::class)
class ItemSheetRestoreTest {
    private val items = FakeItems("sam")
    private val opened =
        ListItem("i1", "Alien", true, 1979, null, "sam", Instant.ofEpochMilli(5), Instant.ofEpochMilli(7), "kim")

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun model(saved: SavedStateHandle) = ItemSheetViewModel(items, { 0L }, saved)

    /** The saved values a new process starts from. */
    private fun SavedStateHandle.afterDeath() = SavedStateHandle(keys().associateWith { get<Any>(it) })

    @Test
    fun anEditedSheetComesBackWithItsTargetAndText() {
        val saved = SavedStateHandle()
        model(saved).apply {
            openEdit("l1", ListKind.COLLECTION, opened, listOf(opened))
            setName("Aliens")
            setReleaseYear("1986")
            setReReleaseYear("2003")
            setHave(false)
        }
        val back = model(saved.afterDeath()).uiState.value
        back.target shouldBe ItemSheetTarget.Edit("l1", ListKind.COLLECTION, opened)
        listOf(back.name, back.releaseYear, back.reReleaseYear, back.have) shouldBe
            listOf("Aliens", "1986", "2003", false)
    }

    @Test
    fun anItemWithoutYearsComesBackWithoutYears() {
        val plain = opened.copy(releaseYear = null)
        val saved = SavedStateHandle()
        model(saved).openEdit("l1", ListKind.PLAIN, plain, listOf(plain))
        (model(saved.afterDeath()).uiState.value.target as ItemSheetTarget.Edit).opened shouldBe plain
    }

    @Test
    fun anAddSheetComesBackWithItsText() {
        val saved = SavedStateHandle()
        model(saved).apply {
            openAdd("l1", ListKind.COLLECTION, emptyList())
            setName("Blade")
        }
        val back = model(saved.afterDeath()).uiState.value
        back.target shouldBe ItemSheetTarget.Add("l1", ListKind.COLLECTION)
        back.name shouldBe "Blade"
    }

    @Test
    fun aClosedSheetStaysClosed() {
        val saved = SavedStateHandle()
        model(saved).apply {
            openEdit("l1", ListKind.PLAIN, opened, listOf(opened))
            close()
        }
        model(saved.afterDeath()).uiState.value.target shouldBe null
    }

    @Test
    fun noSavedStateIsNoSheet() {
        model(SavedStateHandle()).uiState.value.target shouldBe null
    }
}
