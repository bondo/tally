package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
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

/** M2-32.3 (ITEM-01; wireframes 07 and 23): what the add sheet shows and sends, English and Danish. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddItemSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private var adds = 0
    private var dones = 0
    private val haves = mutableListOf<Boolean>()
    private val names = mutableListOf<String>()
    private val releases = mutableListOf<String>()
    private val reReleases = mutableListOf<String>()

    private val none = ItemDraftErrors(null, null, null)

    private fun state(
        kind: ListKind = ListKind.COLLECTION,
        text: ItemSheetText = ItemSheetText("", "", ""),
        errors: ItemDraftErrors? = null,
        have: Boolean = false,
    ) = AddItemSheetState(
        ItemFieldsState(kind, text, errors, duplicateHint = false, maxYear = 2076),
        listFull = false,
        have = have,
    )

    private fun AddItemSheetState.withFields(change: ItemFieldsState.() -> ItemFieldsState) =
        copy(fields = fields.change())

    private fun show(state: AddItemSheetState) =
        compose.setContent {
            TallyTheme(false) {
                AddItemSheet(
                    state,
                    AddItemSheetActions(
                        onName = { names += it },
                        onReleaseYear = { releases += it },
                        onReReleaseYear = { reReleases += it },
                        onHave = { haves += it },
                        onAdd = { adds++ },
                        onDone = { dones++ },
                    ),
                )
            }
        }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    // trace: M2-95 ITEM-01.10 ITEM-04.4
    @Test
    @Config(qualifiers = "en")
    fun theHaveBoxIsShownUncheckedWithItsLabelAndTapsCallBack() {
        show(state(ListKind.PLAIN))
        compose.onNodeWithText("I have it").assertIsDisplayed().assertIsOff()
        compose.onNodeWithText("I have it").performClick()
        haves shouldBe listOf(true)
    }

    @Test
    @Config(qualifiers = "da")
    fun theHaveBoxHasTheDanishLabelAndShowsATickedState() {
        show(state(ListKind.COLLECTION, have = true))
        compose.onNodeWithText("Jeg har den").assertIsDisplayed().assertIsOn()
        compose.onNodeWithText("Jeg har den").performClick()
        haves shouldBe listOf(false)
    }

    @Test
    @Config(qualifiers = "en")
    fun aPlainListAsksOnlyForTheName() {
        show(state(ListKind.PLAIN))
        compose.onNodeWithText("Add item").assertIsDisplayed()
        field("Name").assertIsDisplayed()
        compose.onNodeWithText("Release year").assertDoesNotExist()
        compose.onNodeWithText("Re-release year").assertDoesNotExist()
        compose.onNodeWithText("Optional").assertDoesNotExist()
        compose.onNodeWithText("Already in this list").assertDoesNotExist()
        compose.onNodeWithText("This list is full").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun aCollectionShowsBothYearsMarkedOptional() {
        show(state(ListKind.COLLECTION))
        field("Release year").assertIsDisplayed()
        field("Re-release year").assertIsDisplayed()
        compose.onAllNodesWithText("Optional").assertCountEquals(2)
    }

    @Test
    @Config(qualifiers = "en")
    fun theLargestYearFollowsTheArgumentNotAFixedNumber() {
        show(state(errors = none.copy(releaseYear = YearError.OutOfRange)).withFields { copy(maxYear = 2080) })
        compose.onNodeWithText("Use a year from 1900 to 2080").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun theDanishYearErrorNamesTheYears() {
        show(state(errors = none.copy(reReleaseYear = YearError.OutOfRange)))
        compose.onNodeWithText("Brug et år fra 1900 til 2076").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun aNameErrorShowsUnderTheName() {
        show(state(errors = none.copy(name = NameError.Empty)))
        compose.onNodeWithText("Enter a name").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun aTooLongNameShowsTheLimit() {
        show(state(errors = none.copy(name = NameError.TooLong)))
        compose.onNodeWithText("Use at most 200 characters").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun theDuplicateHintIsShownQuietlyAndAddStaysEnabled() {
        show(state(text = ItemSheetText("Candle", "", "")).withFields { copy(duplicateHint = true) })
        compose.onNodeWithText("Already in this list").assertIsDisplayed()
        field("Name").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
        compose.onNodeWithText("Add").assertIsEnabled()
        compose.onNodeWithText("Add").performClick()
        adds shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun aFullListShowsTheMessage() {
        show(state().copy(listFull = true))
        compose
            .onNodeWithText("This list is full")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    @Config(qualifiers = "en")
    fun addAndDoneCallBack() {
        show(state())
        compose.onNodeWithText("Add").performClick()
        compose.onNodeWithText("Done").performClick()
        adds shouldBe 1
        dones shouldBe 1
    }

    @Test
    @Config(qualifiers = "da")
    fun danishLabelsAsInTheWireframes() {
        show(state())
        compose.onNodeWithText("Tilføj ting").assertIsDisplayed()
        field("Navn").assertIsDisplayed()
        field("Udgivelsesår").assertIsDisplayed()
        field("Genudgivelsesår").assertIsDisplayed()
        compose.onAllNodesWithText("Valgfrit").assertCountEquals(2)
        compose.onNodeWithText("Færdig").assertIsDisplayed()
        compose.onNodeWithText("Tilføj").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun typingInEachFieldSendsTheText() {
        show(state())
        field("Name").performTextInput("C")
        field("Release year").performTextInput("1")
        field("Re-release year").performTextInput("2")
        names.first() shouldBe "C"
        releases.first() shouldBe "1"
        reReleases.first() shouldBe "2"
    }

    @Test
    @Config(qualifiers = "en")
    fun theNameHasFocusWhenTheSheetOpens() {
        show(state())
        field("Name").assertIsFocused()
    }

    @Test
    @Config(qualifiers = "en")
    fun theKeyboardActionOfTheLastFieldIsAdd() {
        show(state(ListKind.COLLECTION))
        field("Re-release year").performImeAction()
        adds shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun onACollectionTheNameAndTheReleaseYearMoveOnWithoutAdding() {
        show(state(ListKind.COLLECTION))
        field("Name").performImeAction()
        field("Release year").assertIsFocused().performImeAction()
        field("Re-release year").assertIsFocused()
        adds shouldBe 0
    }

    @Test
    @Config(qualifiers = "en")
    fun onAPlainListTheNameIsTheLastFieldAndItsActionIsAdd() {
        show(state(ListKind.PLAIN))
        field("Name").performImeAction()
        adds shouldBe 1
    }

    @Test
    @Config(qualifiers = "da-$PHONE", fontScale = 2.0f)
    fun aLongDanishErrorWrapsAndStaysShown() {
        show(state(errors = none.copy(releaseYear = YearError.OutOfRange, reReleaseYear = YearError.OutOfRange)))
        compose.onAllNodesWithText("Brug et år fra 1900 til 2076").assertCountEquals(2)
        compose.onNodeWithText("Tilføj").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en-$PHONE")
    fun theYearFieldsSitSideBySideWhenBothEmptyLabelsFit() {
        show(state())
        val release = field("Release year").getBoundsInRoot()
        val reRelease = field("Re-release year").getBoundsInRoot()
        release.top shouldBe reRelease.top
    }

    @Test
    @Config(qualifiers = "da-w411dp-h891dp-xxhdpi")
    fun theDanishYearFieldsSitSideBySideOnAWiderPhone() {
        show(state())
        val release = field("Udgivelsesår").getBoundsInRoot()
        val reRelease = field("Genudgivelsesår").getBoundsInRoot()
        release.top shouldBe reRelease.top
    }

    @Test
    @Config(qualifiers = "da-$PHONE", fontScale = 1.0f)
    fun theDanishYearFieldsStackWhenTheEmptyLabelDoesNotFitHalfTheWidth() {
        show(state())
        val release = field("Udgivelsesår").getBoundsInRoot()
        val reRelease = field("Genudgivelsesår").getBoundsInRoot()
        (reRelease.top >= release.bottom) shouldBe true
    }

    @Test
    @Config(qualifiers = "en-$PHONE", fontScale = 2.0f)
    fun theYearFieldsStackAtLargeFontScaleEvenInEnglish() {
        // English fits side by side at 1.0 in this window (above), so only the font scale can make it stack.
        show(state())
        val name = field("Name").getBoundsInRoot()
        val release = field("Release year").getBoundsInRoot()
        val reRelease = field("Re-release year").getBoundsInRoot()
        (release.top >= name.bottom) shouldBe true
        (reRelease.top >= release.bottom) shouldBe true
    }

    private companion object {
        const val PHONE = "w360dp-h640dp-xhdpi"
    }
}
