package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.OFFLINE_BANNER_TAG
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M2-31.2 ITEM-04.1 ITEM-04.3 ITEM-04.4 ITEM-05.1 ITEM-05.2 ITEM-05.3 ITEM-05.4 ITEM-05.6
// trace: M2-170.1 ITEM-05.6

private fun item(
    id: String,
    name: String,
    have: Boolean = false,
    year: Int? = null,
    re: Int? = null,
) = ListItem(id, name, have, year, re, "u", Instant.EPOCH, Instant.EPOCH, "u")

private fun loaded(
    rows: List<ListItem>,
    kind: ListKind = ListKind.COLLECTION,
    sharing: Sharing = Sharing.Shared("Anna"),
    progress: Progress = Progress(rows.count { it.have }, rows.size),
    filter: ItemFilter = ItemFilter.ALL,
) = OpenListUiState.Loaded("Christmas mobiles", kind, progress, sharing, rows, filter, rows.isEmpty())

/** M2-31.2 (ITEM-04, ITEM-05; wireframes 05 and 22): what the open list screen shows and does. */
@RunWith(RobolectricTestRunner::class)
class OpenListScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val ticks = mutableListOf<Pair<String, Boolean>>()
    private val edits = mutableListOf<String>()
    private var added = 0
    private var backs = 0
    private val filters = mutableListOf<ItemFilter>()

    private fun show(
        state: OpenListUiState,
        banner: BannerState = BannerState.None,
    ) = compose.setContent {
        TallyTheme(false) {
            OpenListScreenNoOps(
                state,
                onBack = { backs++ },
                onSetHave = { id, have -> ticks += id to have },
                onEditItem = { edits += it },
                onAddItem = { added++ },
                onFilter = { filters += it },
                banner = banner,
            )
        }
    }

    private val rows =
        listOf(
            item("a", "Bell", have = true, year = 1984),
            item("b", "Star", have = true, year = 1985, re = 2015),
            item("c", "Heart", year = 1986),
            item("d", "Reissue only", re = 2020),
            item("e", "Undated"),
        )

    @Test
    @Config(qualifiers = "en")
    fun theHeadingNamesTheListAndTheSummaryShowsProgressAndWhoSharedIt() {
        show(loaded(rows, progress = Progress(12, 30)))
        compose.onNodeWithText("Christmas mobiles").assertIsDisplayed()
        compose.onNodeWithText("12 of 30", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Shared by Anna").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun aPrivateListSaysPrivate() {
        show(loaded(rows, sharing = Sharing.Private))
        compose.onNodeWithText("Private").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun theTextsAreDanish() {
        show(loaded(rows, progress = Progress(12, 30)))
        compose.onNodeWithText("12 af 30", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Delt af Anna").assertIsDisplayed()
        compose.onNodeWithText("Tilføj ting").assertIsDisplayed()
        compose.onNodeWithContentDescription("Jeg har den: Bell").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun eachRowsBoxIsLabelledIHaveItWithTheItemName() {
        show(loaded(rows))
        compose.onNodeWithContentDescription("I have it: Bell").assertIsOn()
        compose.onNodeWithContentDescription("I have it: Heart").assertIsOff()
    }

    @Test
    @Config(qualifiers = "en")
    fun tickingTheBoxTicksWithoutOpeningTheItem() {
        show(loaded(rows))
        compose.onNodeWithContentDescription("I have it: Heart").performClick()
        ticks shouldBe listOf("c" to true)
        edits shouldBe emptyList()
    }

    @Test
    @Config(qualifiers = "en")
    fun tappingATickedBoxUnticks() {
        show(loaded(rows))
        compose.onNodeWithContentDescription("I have it: Bell").performClick()
        ticks shouldBe listOf("a" to false)
    }

    @Test
    @Config(qualifiers = "en")
    fun tappingTheRowOpensItForEditing() {
        show(loaded(rows))
        compose.onNodeWithText("Heart").performClick()
        edits shouldBe listOf("c")
        ticks shouldBe emptyList()
    }

    @Test
    @Config(qualifiers = "en")
    fun theRowsKeepTheOrderGivenAndATickedRowStaysInPlace() {
        show(loaded(rows))
        val tops =
            rows.take(3).map {
                compose
                    .onNodeWithText(it.name, substring = true)
                    .fetchSemanticsNode()
                    .boundsInRoot.top
            }
        tops shouldBe tops.sorted()
    }

    @Test
    @Config(qualifiers = "en")
    fun addItemIsOffered() {
        show(loaded(rows))
        compose.onNodeWithText("Add item").performClick()
        added shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun theBackArrowLeavesTheList() {
        show(loaded(rows))
        compose.onNodeWithContentDescription("Back").performClick()
        backs shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun thirtyOrMoreItemsAreReachableByScrolling() {
        val many = (1..40).map { item("i$it", "Item ${it.toString().padStart(2, '0')}", year = 1900 + it) }
        show(loaded(many))
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToIndex(39)
        compose.onNodeWithText("Item 40").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun theProgressLineStaysInViewWhileScrolling() {
        val many = (1..40).map { item("i$it", "Item ${it.toString().padStart(2, '0')}", year = 1900 + it) }
        show(loaded(many, progress = Progress(12, 40)))
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToIndex(39)
        compose.onNodeWithText("Item 40").assertIsDisplayed()
        compose.onNodeWithText("12 of 40", substring = true).assertIsDisplayed()
    }

    // Wrapping itself is not asserted here: Robolectric's text measurement keeps every name on one line, so only the
    // goldens at Danish 200 % (M2-31.3) can show it. These two check that a long name is shown whole.
    @Test
    @Config(qualifiers = "en")
    fun aLongNameIsShownWhole() {
        show(loaded(listOf(item("a", LONG_EN, year = 1989))))
        compose.onNodeWithText(LONG_EN).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun aLongNameIsShownWholeInDanish() {
        show(loaded(listOf(item("a", LONG_DA, year = 1989))))
        compose.onNodeWithText(LONG_DA).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun theWholeRowIsTheEditTargetAsTallAsTheRow() {
        show(loaded(listOf(item("a", "Milk")), kind = ListKind.PLAIN))
        compose.onNode(hasClickAction() and hasText("Milk")).assertHeightIsAtLeast(Sizes.listRowMin)
    }

    @Test
    @Config(qualifiers = "da")
    fun tickingAndTappingARowWorkInDanishToo() {
        show(loaded(rows))
        compose.onNodeWithContentDescription("Jeg har den: Heart").performClick()
        compose.onNodeWithText("Heart").performClick()
        ticks shouldBe listOf("c" to true)
        edits shouldBe listOf("c")
    }

    // trace: M2-170.1 ITEM-05.6
    @Test
    @Config(qualifiers = "en")
    fun eachChipAsksForItsFilterWhenNoneIsOn() {
        show(loaded(rows))
        compose.onNodeWithText("Missing").assertIsNotSelected().performClick()
        compose.onNodeWithText("Have").assertIsNotSelected().performClick()
        filters shouldBe listOf(ItemFilter.MISSING, ItemFilter.HAVE)
    }

    @Test
    @Config(qualifiers = "en")
    fun theActiveChipShowsEverythingAgainAndTheOtherOneSwitchesToItsFilter() {
        show(loaded(rows.filter { !it.have }, filter = ItemFilter.MISSING))
        compose.onNodeWithText("Have").assertIsNotSelected().performClick()
        compose.onNodeWithText("Missing").assertIsSelected().performClick()
        filters shouldBe listOf(ItemFilter.HAVE, ItemFilter.ALL)
    }

    @Test
    @Config(qualifiers = "en")
    fun theHaveChipIsSelectedAloneAndTurnsItselfOff() {
        show(loaded(rows.filter { it.have }, filter = ItemFilter.HAVE))
        compose.onNodeWithText("Missing").assertIsNotSelected()
        compose.onNodeWithText("Have").assertIsSelected().performClick()
        filters shouldBe listOf(ItemFilter.ALL)
    }

    @Test
    @Config(qualifiers = "da")
    fun theChipsAreDanish() {
        show(loaded(rows))
        compose.onNodeWithText("Mangler").assertIsDisplayed()
        compose.onNodeWithText("Har").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun theChipStaysInViewWhileScrolling() {
        val many = (1..40).map { item("i$it", "Item ${it.toString().padStart(2, '0')}", year = 1900 + it) }
        show(loaded(many))
        compose.onNodeWithTag(OPEN_LIST_ITEMS_TAG).performScrollToIndex(39)
        compose.onNodeWithText("Item 40").assertIsDisplayed()
        compose.onNodeWithText("Missing").assertIsDisplayed()
        compose.onNodeWithText("Have").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun aCollectionRowShowsEachYearOnlyIfSet() {
        show(loaded(rows))
        compose.onNodeWithText("1984").assertIsDisplayed()
        compose.onNodeWithText("1985 \u00B7 Re-released 2015").assertIsDisplayed()
        compose.onNodeWithText("Re-released 2020").assertIsDisplayed()
        compose.onAllNodesWithText("Re-released", substring = true).assertCountEquals(2)
    }

    @Test
    @Config(qualifiers = "da")
    fun theYearsAreDanish() {
        show(loaded(rows))
        compose.onNodeWithText("1985 \u00B7 Genudgivet 2015").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun aPlainListShowsNoYearsEvenIfTheDataHasThem() {
        show(loaded(rows, kind = ListKind.PLAIN))
        compose.onNodeWithText("1984").assertDoesNotExist()
        compose.onAllNodesWithText("Re-released", substring = true).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "en")
    fun whileLoadingNothingIsDrawn() {
        show(OpenListUiState.Loading)
        compose.onNodeWithText("Add item").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun theOfflineBannerShowsWhileOfflineAndTickingStillWorks() {
        show(loaded(listOf(item("a", "Heart"))), banner = BannerState.Offline)
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription("I have it: Heart").performClick()
        ticks shouldBe listOf("a" to true)
    }

    @Test
    fun noBannerWhileOnline() {
        show(loaded(listOf(item("a", "Heart"))), banner = BannerState.None)
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertDoesNotExist()
    }

    // trace: M2-116 SYNC-01.4
    @Test
    @Config(qualifiers = "en")
    fun theOfflineBannerShowsWhileTheListIsStillLoadingWithNothingClaimedAboutIt() {
        show(OpenListUiState.Loading, banner = BannerState.Offline)
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertIsDisplayed()
        compose.onNodeWithText(NOT_ON_PHONE_EN).assertDoesNotExist()
    }

    // trace: M2-116 SYNC-01.4
    @Test
    @Config(qualifiers = "en")
    fun offlineAListThisPhoneHasNotReadSaysItNeedsAConnection() {
        show(OpenListUiState.NotOnPhone, banner = BannerState.Offline)
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertIsDisplayed()
        compose.onNodeWithText(NOT_ON_PHONE_EN).assertIsDisplayed()
        compose.onNodeWithText("Add item").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        backs shouldBe 1
    }

    // trace: M2-116
    @Test
    @Config(qualifiers = "da")
    fun itSaysSoInDanishToo() {
        show(OpenListUiState.NotOnPhone, banner = BannerState.Offline)
        compose.onNodeWithText(NOT_ON_PHONE_DA).assertIsDisplayed()
    }

    // trace: M2-116
    @Test
    @Config(qualifiers = "en")
    fun onlineAListNotReadYetIsBlankWhileItArrives() {
        show(OpenListUiState.NotOnPhone, banner = BannerState.None)
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertDoesNotExist()
        compose.onNodeWithText(NOT_ON_PHONE_EN).assertDoesNotExist()
    }

    // trace: M2-116
    @Test
    @Config(qualifiers = "en")
    fun whileOnlineWithChangesWaitingAListNotReadYetDoesNotAskForAConnection() {
        show(OpenListUiState.NotOnPhone, banner = BannerState.Waiting)
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertDoesNotExist()
        compose.onNodeWithText(NOT_ON_PHONE_EN).assertDoesNotExist()
    }
}

private const val NOT_ON_PHONE_EN = "The items of this list are not on this phone yet. It needs a connection."
private const val NOT_ON_PHONE_DA =
    "Listens ting er ikke hentet til denne telefon endnu. Det kræver internetforbindelse."
private const val LONG_EN = "Angel with trumpet and two small stars, gold-plated, hand-painted, from the 1989 box"
private const val LONG_DA = "Engel med trompet og to sm\u00E5 stjerner, forgyldt, h\u00E5ndmalet, fra kassen fra 1989"
