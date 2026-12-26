package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-30.2 LIST-03.1 LIST-03.2

/** M2-30.2 (LIST-03; wireframes 04 and 10): the list menu's Rename entry and the rename dialog, English and Danish. */
@RunWith(RobolectricTestRunner::class)
class RenameListDialogTest {
    @get:Rule
    val compose = createComposeRule()

    private var renames = 0
    private var cancels = 0
    private val asked = mutableListOf<String>()

    private fun dialog(draft: RenameDraft) =
        compose.setContent {
            TallyTheme(false) { RenameListDialog(draft, RenameListActions({}, { renames++ }, { cancels++ })) }
        }

    private fun screen() =
        compose.setContent {
            TallyTheme(false) {
                OpenListScreenNoOps(
                    OpenListUiState.Loaded(
                        "Board games",
                        ListKind.PLAIN,
                        Progress(0, 0),
                        Sharing.Private,
                        emptyList(),
                        filter = ItemFilter.ALL,
                        empty = true,
                    ),
                    onRename = { asked += it },
                )
            }
        }

    @Test
    @Config(qualifiers = "en")
    fun theMenuOffersRenameAndAsksWithTheCurrentName() {
        screen()
        compose.onNodeWithText("Rename list").assertDoesNotExist()
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText("Rename list").assertIsDisplayed()
        compose.onNodeWithText("Rename list").performClick()
        asked shouldBe listOf("Board games")
    }

    @Test
    @Config(qualifiers = "da")
    fun theMenuIsInDanish() {
        screen()
        compose.onNodeWithContentDescription("Listemenu").performClick()
        compose.onNodeWithText("Omdøb liste").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun theDialogShowsTheCurrentNameAndRenamesOrCancels() {
        dialog(RenameDraft("Board games", null))
        compose.onNodeWithText("Rename list").assertIsDisplayed()
        compose.onNodeWithText("Board games").assertIsDisplayed()
        compose.onNodeWithText("Rename").performClick()
        renames shouldBe 1
        compose.onNodeWithText("Cancel").performClick()
        cancels shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun anEmptyNameShowsTheFieldError() {
        dialog(RenameDraft("", NameError.Empty))
        compose.onNodeWithText("Enter a name").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun aTooLongNameShowsTheFieldErrorInDanish() {
        dialog(RenameDraft("x", NameError.TooLong))
        compose.onNodeWithText("Brug højst 80 tegn").assertIsDisplayed()
        compose.onNodeWithText("Omdøb").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun aDraftForAnotherListShowsNoDialog() {
        val model =
            RenameListViewModel(
                FakeLists("sam"),
                FakeSessionState(),
                SavedStateHandle(),
            ).apply { open("l1", "Games") }
        compose.setContent { TallyTheme(false) { RenameListRoute(model, "l2") } }
        compose.onNodeWithText("Rename list").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun aDraftForThisListShowsTheDialog() {
        val model =
            RenameListViewModel(
                FakeLists("sam"),
                FakeSessionState(),
                SavedStateHandle(),
            ).apply { open("l1", "Games") }
        compose.setContent { TallyTheme(false) { RenameListRoute(model, "l1") } }
        compose.onNodeWithText("Rename list").assertIsDisplayed()
    }

    // trace: M2-314
    @Test
    @Config(qualifiers = "da")
    fun theFieldsErrorForTalkBackIsTheLimit() {
        dialog(RenameDraft("x", NameError.TooLong))
        compose
            .onNode(
                hasSetTextAction(),
            ).assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Brug højst 80 tegn"))
    }
}
