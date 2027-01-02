package dk.bjarkebjarke.tally

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dk.bjarkebjarke.tally.account.NameEdit
import dk.bjarkebjarke.tally.account.YourNameActions
import dk.bjarkebjarke.tally.account.YourNameDialog
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.hasDuplicateName
import dk.bjarkebjarke.tally.home.CreateListActions
import dk.bjarkebjarke.tally.home.CreateListDialog
import dk.bjarkebjarke.tally.home.CreateListDraft
import dk.bjarkebjarke.tally.household.HouseholdActions
import dk.bjarkebjarke.tally.household.HouseholdScreen
import dk.bjarkebjarke.tally.household.HouseholdUiState
import dk.bjarkebjarke.tally.household.ManageActions
import dk.bjarkebjarke.tally.openlist.EditItemSheet
import dk.bjarkebjarke.tally.openlist.EditItemSheetActions
import dk.bjarkebjarke.tally.openlist.EditItemSheetState
import dk.bjarkebjarke.tally.openlist.ItemFieldsState
import dk.bjarkebjarke.tally.openlist.ItemSheetText
import dk.bjarkebjarke.tally.openlist.RenameDraft
import dk.bjarkebjarke.tally.openlist.RenameListActions
import dk.bjarkebjarke.tally.openlist.RenameListDialog
import dk.bjarkebjarke.tally.signin.CreateAccountEdits
import dk.bjarkebjarke.tally.signin.CreateAccountScreen
import dk.bjarkebjarke.tally.signin.CreateAccountUiState
import dk.bjarkebjarke.tally.start.NameStepActions
import dk.bjarkebjarke.tally.start.NameStepScreen
import dk.bjarkebjarke.tally.start.NameStepUiState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

private const val PASTED = "Mælk\r\nBrød\n\nÆg"
private const val ONE_LINE = "Mælk Brød Æg"

/**
 * trace: M2-337 ITEM-01.1 ITEM-01.9 LIST-02.1 LIST-03.1
 *
 * Every field for the name of an item, a list, a household or a person turns a run of line breaks into one space as
 * it is pasted or typed, and a stored name with line breaks is not changed by opening it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class LineBreaksInNamesTest {
    @get:Rule
    val compose = createComposeRule()

    private var name by mutableStateOf("")
    private val reported = mutableListOf<String>()

    private fun take(text: String) {
        reported += text
        name = text
    }

    private fun show(
        stored: String = "",
        content: @Composable () -> Unit,
    ) {
        name = stored
        compose.setContent { TallyTheme(false, content) }
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    private fun pasteInto(label: String) {
        field(label).performTextInput(PASTED)
        compose.waitForIdle()
        name shouldBe ONE_LINE
        field(label).assert(
            SemanticsMatcher("shows one line") {
                it.config[SemanticsProperties.EditableText].text == ONE_LINE
            },
        )
    }

    @Composable
    private fun Item() =
        EditItemSheet(
            EditItemSheetState(
                ItemFieldsState(ListKind.PLAIN, ItemSheetText(name, "", ""), null, false, 2076),
                false,
            ),
            EditItemSheetActions(::take, {}, {}, {}, {}, {}, {}),
        )

    @Composable
    private fun Rename() = RenameListDialog(RenameDraft(name, null), RenameListActions(::take, {}, {}))

    @Test
    fun theItemName() {
        show { Item() }
        pasteInto("Name")
    }

    @Test
    fun theNewListName() {
        show {
            CreateListDialog(CreateListDraft(name, ListKind.PLAIN, null), CreateListActions(::take, {}, {}, {}))
        }
        pasteInto("List name")
    }

    @Test
    fun theRenamedListName() {
        show { Rename() }
        pasteInto("List name")
    }

    @Test
    fun theHouseholdName() {
        show {
            HouseholdScreen(
                HouseholdUiState(loaded = true, newName = name),
                HouseholdActions({}, ::take, {}, {}, {}, {}, {}, ManageActions({}, {}, {}), {}),
            )
        }
        pasteInto("Household name")
    }

    @Test
    fun yourName() {
        show { YourNameDialog(NameEdit(name), YourNameActions({}, ::take, {}, {})) }
        pasteInto("Your name")
    }

    @Test
    fun theNameStep() {
        show { NameStepScreen(NameStepUiState(name = name), NameStepActions(::take, {}, {})) }
        pasteInto("Your name")
    }

    @Test
    fun theNameOfANewAccount() {
        show {
            CreateAccountScreen(CreateAccountUiState(name = name), {}, CreateAccountEdits(::take, {}, {}, {}, {}))
        }
        pasteInto("Your name")
    }

    @Test
    fun aPasteInTheMiddleLeavesTheCursorAfterThePastedText() {
        show { Item() }
        field("Name").performTextInput("ad")
        field("Name").performTextInputSelection(TextRange(1))
        field("Name").performTextInput("b\r\nc")
        field("Name").performTextInput("!")
        compose.waitForIdle()
        name shouldBe "ab c!d"
    }

    @Test
    fun aPasteInTheMiddleOfAListNameLeavesTheCursorAfterThePastedText() {
        show { Rename() }
        field("List name").performTextInput("ad")
        field("List name").performTextInputSelection(TextRange(1))
        field("List name").performTextInput("b\r\nc")
        field("List name").performTextInput("!")
        compose.waitForIdle()
        name shouldBe "ab c!d"
    }

    // trace: M2-337 ITEM-01.9
    @Test
    fun aPastedNameThatIsAlreadyInTheListShowsTheHint() {
        val inList = listOf(ListItem("1", ONE_LINE, false, null, null, null, Instant.EPOCH, Instant.EPOCH, null))
        show {
            EditItemSheet(
                EditItemSheetState(
                    ItemFieldsState(
                        ListKind.PLAIN,
                        ItemSheetText(name, "", ""),
                        null,
                        hasDuplicateName(name, inList),
                        2076,
                    ),
                    false,
                ),
                EditItemSheetActions(::take, {}, {}, {}, {}, {}, {}),
            )
        }
        field("Name").performTextInput("$PASTED\r\n")
        compose.onNodeWithText("Already in this list", useUnmergedTree = true).assertExists()
    }

    @Test
    fun anEditOfAStoredNameWithLineBreaksPutsItOnOneLine() {
        show(PASTED) { Item() }
        field("Name").performTextInput("!")
        compose.waitForIdle()
        name shouldBe "$ONE_LINE!"
    }

    @Test
    fun theEmailOfANewAccountIsLeftAsTyped() {
        show {
            CreateAccountScreen(CreateAccountUiState(email = name), {}, CreateAccountEdits({}, ::take, {}, {}, {}))
        }
        field("Email").performTextInput("a\r\nb")
        compose.waitForIdle()
        name shouldBe "a\r\nb"
    }

    // The keyboard's composing range keeps suggestions and autocorrect working while a word is typed.
    @Test
    fun theComposingRangeMovesWithTheTextPastALineBreak() {
        val typed = TextFieldValue("a\r\nbc", TextRange(5), TextRange(3, 5))
        oneLineEdit(TextFieldValue("a"), typed) shouldBe TextFieldValue("a bc", TextRange(4), TextRange(2, 4))
    }

    @Test
    fun theComposingRangeOfTextWithoutLineBreaksIsUnchanged() {
        val typed = TextFieldValue("ab cd", TextRange(5), TextRange(3, 5))
        oneLineEdit(TextFieldValue("ab "), typed) shouldBe typed
    }

    @Test
    fun openingAStoredItemWithLineBreaksChangesNothing() {
        show(PASTED) { Item() }
        field("Name").performTextInputSelection(TextRange(2))
        compose.waitForIdle()
        reported shouldBe emptyList<String>()
        name shouldBe PASTED
    }

    @Test
    fun openingAStoredListNameWithLineBreaksChangesNothing() {
        show(PASTED) { Rename() }
        field("List name").performTextInputSelection(TextRange(2))
        compose.waitForIdle()
        reported shouldBe emptyList<String>()
        name shouldBe PASTED
    }
}
