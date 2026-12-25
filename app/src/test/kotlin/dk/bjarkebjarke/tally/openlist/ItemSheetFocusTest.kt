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
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeItems
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/** M2-313 (issue #1207, A-04): the add sheet after an add, over the real view model. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ItemSheetFocusTest {
    @get:Rule
    val compose = createComposeRule()

    private val items = FakeItems("sam")
    private val model = ItemSheetViewModel(items, SavedStateHandle())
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
}
