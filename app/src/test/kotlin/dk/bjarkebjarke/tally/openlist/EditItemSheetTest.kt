package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.YearError
import dk.bjarkebjarke.tally.domain.list.ItemDraftErrors
import dk.bjarkebjarke.tally.domain.list.ListKind
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** M2-32.4 (ITEM-02, ITEM-04.4; wireframe 08): what the edit sheet shows and sends, English and Danish. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditItemSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private var saves = 0
    private var cancels = 0
    private var removes = 0
    private val names = mutableListOf<String>()
    private val haves = mutableListOf<Boolean>()

    private val none = ItemDraftErrors(null, null, null)

    private fun state(
        kind: ListKind = ListKind.COLLECTION,
        text: ItemSheetText = ItemSheetText("Star", "1985", "2015"),
        errors: ItemDraftErrors? = null,
        have: Boolean = false,
    ) = EditItemSheetState(ItemFieldsState(kind, text, errors, duplicateHint = false, maxYear = 2076), have)

    private fun show(state: EditItemSheetState) =
        compose.setContent {
            TallyTheme(false) {
                EditItemSheet(
                    state,
                    EditItemSheetActions(
                        onName = { names += it },
                        onReleaseYear = {},
                        onReReleaseYear = {},
                        onHave = { haves += it },
                        onSave = { saves++ },
                        onCancel = { cancels++ },
                        onRemove = { removes++ },
                    ),
                )
            }
        }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    @Test
    @Config(qualifiers = "en")
    fun theFieldsShowTheItemsNameAndYears() {
        show(state())
        compose.onNodeWithText("Edit item").assertIsDisplayed()
        field("Name").assertTextContains("Star")
        field("Release year").assertTextContains("1985")
        field("Re-release year").assertTextContains("2015")
    }

    @Test
    @Config(qualifiers = "en")
    fun aPlainListShowsNoYears() {
        show(state(ListKind.PLAIN, ItemSheetText("Star", "", "")))
        field("Name").assertTextContains("Star")
        compose.onNodeWithText("Release year").assertDoesNotExist()
        compose.onNodeWithText("Re-release year").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun aClearedNameShowsTheErrorOnSave() {
        show(state(text = ItemSheetText("", "1985", "2015"), errors = none.copy(name = NameError.Empty)))
        compose.onNodeWithText("Enter a name").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun aClearedYearIsShownEmptyWithNoError() {
        show(state(text = ItemSheetText("Star", "", "2015"), errors = none))
        compose.onNodeWithText("Use a year from 1900 to 2076").assertDoesNotExist()
        field("Release year").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
    }

    @Test
    @Config(qualifiers = "en")
    fun theHaveBoxIsLabelledAndCallsBack() {
        show(state(have = false))
        val box = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))
        box.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        compose.onNodeWithText("I have it").assertIsDisplayed().performClick()
        haves shouldBe listOf(true)
    }

    @Test
    @Config(qualifiers = "en")
    fun theHaveRowIsAtLeast48DpTall() {
        show(state())
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState)).assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "en")
    fun aTickedHaveBoxShowsTicked() {
        show(state(have = true))
        compose
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        compose.onNodeWithText("I have it").performClick()
        haves shouldBe listOf(false)
    }

    @Test
    @Config(qualifiers = "en")
    fun saveAndCancelCallBackAndThereIsNoRemove() {
        show(state())
        compose.onNodeWithText("Remove").assertDoesNotExist()
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Cancel").performClick()
        saves shouldBe 1
        cancels shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun theKeyboardActionOfTheLastFieldIsSave() {
        show(state())
        field("Re-release year").performImeAction()
        saves shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun typingInTheNameSendsTheText() {
        show(state())
        field("Name").performTextInput("r")
        names shouldBe listOf("Starr")
    }

    @Test
    @Config(qualifiers = "en")
    fun theNameHasFocusWhenTheSheetOpens() {
        show(state())
        field("Name").assertIsFocused()
    }

    @Test
    @Config(qualifiers = "da")
    fun danishLabelsAsInTheWireframes() {
        show(state())
        compose.onNodeWithText("Rediger ting").assertIsDisplayed()
        field("Navn").assertIsDisplayed()
        compose.onNodeWithText("Jeg har den").assertIsDisplayed()
        compose.onNodeWithText("Annuller").assertIsDisplayed()
        compose.onNodeWithText("Gem").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da-w360dp-h640dp-xhdpi", fontScale = 2.0f)
    fun aLongDanishErrorWrapsAndSaveStaysShown() {
        show(state(errors = none.copy(releaseYear = YearError.OutOfRange)))
        compose.onNodeWithText("Brug et år fra 1900 til 2076").assertIsDisplayed()
        compose.onNodeWithText("Gem").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun removeIsOnTheSheetAndCallsBackWithoutSaving() {
        show(state())
        compose.onNodeWithText("Remove").assertIsDisplayed().performClick()
        removes shouldBe 1
        saves shouldBe 0
    }

    @Test
    @Config(qualifiers = "da")
    fun removeIsFjernInDanish() {
        show(state())
        compose.onNodeWithText("Fjern").assertIsDisplayed()
    }
}
