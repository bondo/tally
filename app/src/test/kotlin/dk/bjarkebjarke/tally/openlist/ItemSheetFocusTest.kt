package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeItems
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/** M2-313 (issue #1207, A-04 and A-05): the item sheets after an add and after a rotation, over the real view model. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ItemSheetFocusTest {
    @get:Rule
    val compose = createComposeRule()

    private val items = FakeItems("sam")
    private var gate = CompletableDeferred(Unit) // completed: an add answers at once
    private val heldBack =
        object : Items by items {
            override suspend fun add(
                listId: String,
                fields: ItemFields,
                have: Boolean,
            ): ItemAdd = gate.await().let { items.add(listId, fields, have) }
        }
    private val model = ItemSheetViewModel(heldBack, SavedStateHandle())
    private val restoration = StateRestorationTester(compose)

    private fun show(count: Int = 0) {
        val list = TallyList("l1", ListKind.COLLECTION, "Bells", "sam", null, Instant.EPOCH, Instant.EPOCH, count, 0)
        items.seed(list)
        restoration.setContent {
            TallyTheme(false) {
                val sheet by model.uiState.collectAsState()
                ItemSheetRoute(
                    sheet,
                    ItemSheetCallbacks(
                        model::setName,
                        model::setReleaseYear,
                        model::setReReleaseYear,
                        model::setHave,
                        model::add,
                        model::save,
                        model::close,
                        model::close,
                    ),
                )
            }
        }
        compose.runOnIdle { model.openAdd("l1", ListKind.COLLECTION, emptyList()) }
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    private fun addFromTheLastField(
        name: String,
        nameLabel: String = "Name",
        releaseLabel: String = "Release year",
        lastLabel: String = "Re-release year",
    ) {
        field(nameLabel).performTextInput(name)
        field(nameLabel).performImeAction()
        field(releaseLabel).performTextInput("1984")
        field(releaseLabel).performImeAction()
        field(lastLabel).performTextInput("2015")
        field(lastLabel).performImeAction()
        compose.waitForIdle()
    }

    private fun announced(text: String) =
        compose
            .onNodeWithText(text)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

    // trace: M2-313 ITEM-01.8
    @Test
    @Config(qualifiers = "en")
    fun afterAnAddTheCursorIsInTheNameAndTheItemIsAnnounced() {
        show()
        addFromTheLastField("Bell")
        field("Name").assertIsFocused()
        announced("“Bell” added")
    }

    @Test
    @Config(qualifiers = "da")
    fun theAnnouncementIsDanish() {
        show()
        addFromTheLastField("Klokke", "Navn", "Udgivelsesår", "Genudgivelsesår")
        field("Navn").assertIsFocused()
        announced("»Klokke« er tilføjet")
    }

    @Test
    @Config(qualifiers = "en")
    fun theNextAddMovesTheCursorToTheNameAgain() {
        show()
        addFromTheLastField("Bell")
        addFromTheLastField("Star")
        field("Name").assertIsFocused()
        announced("“Star” added")
        compose.onAllNodesWithText("“Bell” added").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "en")
    fun theAnnouncementGoesWhenTheNextItemIsTyped() {
        show()
        addFromTheLastField("Bell")
        field("Name").performTextInput("S")
        compose.onAllNodesWithText("“Bell” added").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "en")
    fun anAddToAFullListSaysNothingWasAddedAndLeavesTheCursor() {
        show(count = 2000)
        addFromTheLastField("Bell")
        compose.onNodeWithText("This list is full").assertIsDisplayed()
        compose.onAllNodesWithText("“Bell” added").assertCountEquals(0)
        field("Re-release year").assertIsFocused()
    }

    @Test
    @Config(qualifiers = "en")
    fun anInvalidAddSaysNothingWasAddedAndLeavesTheCursor() {
        show()
        field("Re-release year").performTextInput("1")
        field("Re-release year").performImeAction()
        compose.onAllNodesWithText("“” added").assertCountEquals(0)
        field("Re-release year").assertIsFocused()
    }

    @Test
    @Config(qualifiers = "da-w640dp-h360dp-land-xhdpi", fontScale = 2.0f)
    fun theAnnouncementIsInViewSidewaysAtLargeText() {
        show()
        addFromTheLastField("Klokke", "Navn", "Udgivelsesår", "Genudgivelsesår")
        field("Navn").assertIsFocused()
        announced("»Klokke« er tilføjet")
    }

    // So low that the sheet has to scroll back up to show the line
    @Test
    @Config(qualifiers = "da-w360dp-h320dp-port-xhdpi", fontScale = 2.0f)
    fun theSheetScrollsBackToTheAnnouncement() {
        show()
        addFromTheLastField("Klokke", "Navn", "Udgivelsesår", "Genudgivelsesår")
        announced("»Klokke« er tilføjet")
    }

    // trace: M2-338 ITEM-01.8
    @Test
    @Config(qualifiers = "en")
    fun anAddThatAnswersWhileTheNextItemIsTypedLeavesTheCursor() {
        show()
        gate = CompletableDeferred()
        addFromTheLastField("Bell")
        field("Release year").performTextClearance()
        field("Release year").performTextInput("19")
        compose.runOnIdle { gate.complete(Unit) }
        compose.waitForIdle()
        field("Release year").assertIsFocused().performTextInput("86")
        model.uiState.value.releaseYear shouldBe "1986"
        model.uiState.value.name shouldBe ""
    }

    private fun rotate() {
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
    }

    private fun openStar() {
        val star = ListItem("1", "Star", false, null, null, "sam", Instant.EPOCH, Instant.EPOCH, "sam")
        compose.runOnIdle {
            model.close()
            model.openEdit("l1", ListKind.COLLECTION, star, listOf(star))
        }
    }

    // trace: M2-313
    @Test
    @Config(qualifiers = "en")
    fun aRotationKeepsTheCursorAtTheEndOfTheYearBeingTyped() {
        show()
        field("Release year").performTextInput("19")
        rotate()
        field("Release year").assertIsFocused().performTextInput("84")
        model.uiState.value.releaseYear shouldBe "1984"
        model.uiState.value.name shouldBe ""
    }

    // trace: M2-313
    @Test
    @Config(qualifiers = "en")
    fun aRotationOfTheEditSheetLeavesTheNameAlone() {
        show()
        openStar()
        field("Re-release year").performTextInput("20")
        rotate()
        field("Re-release year").assertIsFocused().performTextInput("15")
        model.uiState.value.reReleaseYear shouldBe "2015"
        model.uiState.value.name shouldBe "Star"
    }

    @Test
    @Config(qualifiers = "en")
    fun aRotationAfterAnAddDoesNotMoveTheCursorBackToTheName() {
        show()
        addFromTheLastField("Bell")
        field("Release year").performTextInput("19")
        rotate()
        field("Release year").assertIsFocused()
    }

    @Test
    @Config(qualifiers = "en")
    fun aSheetOpenedAgainStartsOnTheName() {
        show()
        field("Release year").performTextInput("19")
        compose.runOnIdle { model.close() }
        compose.waitForIdle()
        compose.runOnIdle { model.openAdd("l1", ListKind.COLLECTION, emptyList()) }
        compose.waitForIdle()
        field("Name").assertIsFocused()
    }
}
