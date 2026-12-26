package dk.bjarkebjarke.tally.home

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.list.ListKind
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M2-30.1 (LIST-02; wireframe 04): what the create-list dialog shows and sends, English and Danish. */
@RunWith(RobolectricTestRunner::class)
class CreateListDialogTest {
    @get:Rule
    val compose = createComposeRule()

    private var created = 0
    private var cancelled = 0
    private val kinds = mutableListOf<ListKind>()

    private fun show(draft: CreateListDraft) =
        compose.setContent {
            TallyTheme(false) {
                CreateListDialog(
                    draft,
                    CreateListActions(
                        onName = {},
                        onKind = { kinds += it },
                        onCreate = { created++ },
                        onCancel = { cancelled++ },
                    ),
                )
            }
        }

    @Test
    @Config(qualifiers = "en")
    fun showsTheNameFieldAndTheTwoTypesWithPlainChosenAndThatTheTypeIsFixed() {
        show(CreateListDraft("", ListKind.PLAIN, null))
        compose.onNodeWithText("New list").assertIsDisplayed()
        compose.onNodeWithText("List name").assertIsDisplayed()
        compose.onNodeWithText("Plain list").assertIsSelected()
        compose.onNodeWithText("Collection").assertIsNotSelected()
        compose.onNodeWithText("Items with a name, sorted by name").assertIsDisplayed()
        compose.onNodeWithText("Items with release and re-release year, sorted by year").assertIsDisplayed()
        compose.onNodeWithText("The type cannot be changed later.").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun anEmptyNameShowsTheFieldError() {
        show(CreateListDraft("", ListKind.PLAIN, NameError.Empty))
        compose.onNodeWithText("Enter a name").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun aTooLongNameShowsTheLimit() {
        show(CreateListDraft("x", ListKind.PLAIN, NameError.TooLong))
        compose.onNodeWithText("Use at most 80 characters").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun choosingCollectionAndTappingCreateAndCancelSendThem() {
        show(CreateListDraft("Movies", ListKind.PLAIN, null))
        compose.onNodeWithText("Collection").performClick()
        kinds shouldBe listOf(ListKind.COLLECTION)
        compose.onNodeWithText("Create").performClick()
        created shouldBe 1
        compose.onNodeWithText("Cancel").performClick()
        cancelled shouldBe 1
    }

    @Test
    @Config(qualifiers = "da")
    fun isInDanish() {
        show(CreateListDraft("", ListKind.PLAIN, NameError.Empty))
        compose.onNodeWithText("Ny liste").assertIsDisplayed()
        compose.onNodeWithText("Listens navn").assertIsDisplayed()
        compose.onNodeWithText("Skriv et navn").assertIsDisplayed()
        compose.onNodeWithText("Almindelig liste").assertIsSelected()
        compose.onNodeWithText("Samling").assertIsDisplayed()
        compose.onNodeWithText("Typen kan ikke ændres senere.").assertExists()
        compose.onNodeWithText("Opret").assertIsDisplayed()
        compose.onNodeWithText("Annuller").assertIsDisplayed()
    }

    // trace: M2-314
    @Test
    @Config(qualifiers = "en")
    fun theFieldsErrorForTalkBackIsTheReason() {
        show(CreateListDraft("", ListKind.PLAIN, NameError.Empty))
        compose
            .onNode(
                hasSetTextAction(),
            ).assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Enter a name"))
    }
}
