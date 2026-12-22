package dk.bjarkebjarke.tally.home

import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.OFFLINE_BANNER_TAG
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-29 LIST-01.1 LIST-01.2 LIST-01.3 LIST-01.4
// trace: M2-152 LIST-01.3

private val ROWS =
    listOf(
        ListRow("a", "Christmas mobiles", Progress(12, 30), Sharing.Shared("Anna")),
        ListRow("b", "Indkøb", Progress(2, 11), Sharing.Shared(null)),
        ListRow("c", "Christmas plates", Progress(7, 30), Sharing.Private),
        ListRow("d", "Board games", Progress(0, 0), Sharing.Private),
    )

/** M2-29 (LIST-01; wireframes 02 and 03): what the Lists screen shows and does, one test per criterion. */
@RunWith(RobolectricTestRunner::class)
class HomeScreenListsTest {
    @get:Rule
    val compose = createComposeRule()

    private var created = 0
    private var retried = 0
    private val opened = mutableListOf<String>()

    private fun show(state: ListsUiState) =
        compose.setContent {
            TallyTheme(
                false,
            ) {
                HomeScreenNoOps(
                    state = state,
                    onCreateList = { created++ },
                    onOpenList = { opened += it },
                    onRetry = { retried++ },
                )
            }
        }

    @Test
    @Config(qualifiers = "en")
    fun eachListShowsItsNameItsProgressAndPrivateOrShared() {
        show(ListsUiState.Loaded(ROWS))
        compose.onNodeWithText("Christmas mobiles").assertIsDisplayed()
        compose.onNodeWithText("12 of 30").assertIsDisplayed()
        compose.onNodeWithText("2 of 11").assertIsDisplayed()
        compose.onNodeWithText("7 of 30").assertIsDisplayed()
        compose.onNodeWithText("Shared").assertIsDisplayed()
        compose.onAllNodesWithText("Private", substring = true).assertCountEquals(2)
    }

    @Test
    @Config(qualifiers = "en")
    fun aSharedListFromSomeoneElseNamesTheCreator() {
        show(ListsUiState.Loaded(ROWS))
        compose.onNodeWithText("Shared by Anna").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun aListWithoutItemsSaysSo() {
        show(ListsUiState.Loaded(ROWS))
        compose.onNodeWithText("No items yet").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun theTextsAreDanish() {
        show(ListsUiState.Loaded(ROWS))
        compose.onNodeWithText("12 af 30").assertIsDisplayed()
        compose.onNodeWithText("Delt af Anna").assertIsDisplayed()
        compose.onNodeWithText("Delt").assertIsDisplayed()
        compose.onNodeWithText("Ingen ting endnu").assertIsDisplayed()
        compose.onNodeWithText("Opret liste").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun theRowsKeepTheOrderGiven() {
        show(ListsUiState.Loaded(ROWS))
        val tops =
            ROWS.map {
                compose
                    .onNodeWithText(it.name)
                    .fetchSemanticsNode()
                    .positionInRoot.y
            }
        tops shouldBe tops.sorted()
    }

    @Test
    @Config(qualifiers = "en")
    fun tappingARowOpensThatList() {
        show(ListsUiState.Loaded(ROWS))
        compose.onNodeWithText("Christmas plates").assertHasClickAction()
        compose.onNodeWithText("Christmas plates").performClick()
        opened shouldBe listOf("c")
    }

    @Test
    @Config(qualifiers = "en")
    fun noListsShowTheEmptyStateWithCreateList() {
        show(ListsUiState.Loaded(emptyList()))
        compose.onNodeWithText("No lists yet").assertIsDisplayed()
        compose.onNodeWithText("Create list").performClick()
        created shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun listsThatCouldNotBeReadSayThatWithARetryNotThatThereAreNone() {
        show(ListsUiState.Loaded(emptyList(), failed = true))
        compose.onNodeWithText("No lists yet").assertDoesNotExist()
        compose.onNodeWithText("Could not read your lists. Try again.").assertIsDisplayed()
        compose.onNodeWithText("Try again").performClick()
        retried shouldBe 1
        compose.onNodeWithText("Create list").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun theReadErrorIsDanish() {
        show(ListsUiState.Loaded(emptyList(), failed = true))
        compose.onNodeWithText("Kunne ikke hente dine lister. Prøv igen.").assertIsDisplayed()
        compose.onNodeWithText("Prøv igen").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun listsThatWereReadShowWithoutTheErrorWhenAnotherReadFailed() {
        show(ListsUiState.Loaded(ROWS, failed = true))
        compose.onNodeWithText("Christmas mobiles").assertIsDisplayed()
        compose.onNodeWithText("Try again").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun createListIsThereWithListsToo() {
        show(ListsUiState.Loaded(ROWS))
        compose.onNodeWithText("Create list").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun whileLoadingNeitherTheEmptyStateNorRowsAreShown() {
        show(ListsUiState.Loading)
        compose.onNodeWithText("No lists yet").assertDoesNotExist()
        compose.onNodeWithText("Christmas mobiles").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun theOfflineBannerShowsOnlyWhileOffline() {
        compose.setContent {
            TallyTheme(false) { HomeScreenNoOps(state = ListsUiState.Loaded(ROWS, banner = BannerState.Offline)) }
        }
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertIsDisplayed()
        compose.onNodeWithText("Christmas mobiles").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun noBannerWhileOnline() {
        compose.setContent {
            TallyTheme(false) { HomeScreenNoOps(state = ListsUiState.Loaded(ROWS, banner = BannerState.None)) }
        }
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun theBannerShowsOverTheEmptyStateToo() {
        compose.setContent {
            TallyTheme(
                false,
            ) { HomeScreenNoOps(state = ListsUiState.Loaded(emptyList(), banner = BannerState.Offline)) }
        }
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertIsDisplayed()
        compose.onNodeWithText("No lists yet").assertIsDisplayed()
    }
}
