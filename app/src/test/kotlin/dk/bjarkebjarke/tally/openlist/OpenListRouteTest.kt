package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.OFFLINE_BANNER_TAG
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

// trace: M2-31 ITEM-04.1 ITEM-05.1 ITEM-05.5 LIST-02.1

private fun list(
    id: String,
    name: String = "Indkøb",
) = TallyList(id, ListKind.PLAIN, name, "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

private fun item(
    id: String,
    name: String,
) = ListItem(id, name, false, null, null, "sam", Instant.ofEpochSecond(1), Instant.EPOCH, "sam")

/** M2-31: the open list's route opens the list it is given, leaves it when it is gone and passes the callbacks on. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class OpenListRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val items = FakeItems("sam")
    private val opened = FakeLastOpenedStore()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val model = OpenListViewModel(items, opened, me, FakeHouseholdDetails()) { 9_000L }

    private var backs = 0
    private val added = mutableListOf<Unit>()
    private val edited = mutableListOf<String>()
    private var id by mutableStateOf("l1")

    private fun show() =
        compose.setContent {
            TallyTheme(false) {
                OpenListRoute(model, id, onBack = { backs++ }, onAddItem = { added += Unit }, onEditItem = {
                    edited +=
                        it
                })
            }
        }

    @Test
    fun opensTheListItIsGivenAndStoresWhenItWasOpened() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("Indkøb").assertIsDisplayed()
        compose.onNodeWithText("Milk").assertIsDisplayed()
        opened.times shouldBe mapOf("l1" to 9_000L)
        backs shouldBe 0
    }

    @Test
    fun aNewListOpensOnTheEmptyState() {
        items.seed(list("l1", "Movies"))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("This list is empty").assertIsDisplayed()
    }

    @Test
    fun aListThatIsGoneIsLeftOnceAndNotStamped() {
        show()
        compose.waitForIdle()
        backs shouldBe 1
        opened.times shouldBe emptyMap()
    }

    @Test
    fun aListDeletedWhileOpenIsLeft() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        backs shouldBe 0
        items.seed(list("l1").copy(deleting = true))
        compose.waitForIdle()
        backs shouldBe 1
    }

    @Test
    fun anotherIdOpensThatList() {
        items.seed(list("l1"))
        items.seed(list("l2", "Film"))
        show()
        compose.waitForIdle()
        id = "l2"
        compose.waitForIdle()
        compose.onNodeWithText("Film").assertIsDisplayed()
        opened.times shouldBe mapOf("l1" to 9_000L, "l2" to 9_000L)
    }

    @Test
    fun theCallbacksReachTheCaller() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithText("Add item").performClick()
        compose.onNodeWithText("Milk").performClick()
        added.size shouldBe 1
        edited shouldBe listOf("1")
    }

    @Test
    fun theBoxTicksTheItemWithoutLeavingTheList() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("I have it: Milk").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("1 of 1").assertIsDisplayed()
        edited shouldBe emptyList()
    }

    /** R1-01: a rotation (or theme or language change) keeps the filter and the open list, and stamps the time once. */
    @Test
    fun aConfigurationChangeKeepsTheFilterAndStampsOnce() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        val clock = ArrayDeque(listOf(1L, 2L, 3L))
        val rotating = OpenListViewModel(items, opened, me, FakeHouseholdDetails()) { clock.removeFirst() }
        val tester = StateRestorationTester(compose)
        tester.setContent {
            TallyTheme(false) { OpenListRoute(rotating, "l1", onBack = { backs++ }, changingConfigurations = { true }) }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Show only missing").performClick()
        compose.onNodeWithText("Show only missing").assertIsSelected()
        tester.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithText("Show only missing").assertIsSelected()
        compose.onNodeWithText("Milk").assertIsDisplayed()
        opened.times shouldBe mapOf("l1" to 1L)
        backs shouldBe 0
    }

    @Test
    fun leavingTheRouteForRealClosesTheListSoTheNextOpenStartsAgain() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        var shown by mutableStateOf(true)
        compose.setContent { TallyTheme(false) { if (shown) OpenListRoute(model, "l1", onBack = { backs++ }) } }
        compose.waitForIdle()
        compose.onNodeWithText("Show only missing").performClick()
        shown = false
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
        compose.onNodeWithText("Milk").assertIsDisplayed()
        opened.times shouldBe mapOf("l1" to 9_000L)
    }

    @Test
    fun theOfflineFlagReachesTheScreenAndTheBannerGoesWithIt() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        var offline by mutableStateOf(true)
        compose.setContent { TallyTheme(false) { OpenListRoute(model, "l1", onBack = {}, offline = offline) } }
        compose.waitForIdle()
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertIsDisplayed()
        offline = false
        compose.waitForIdle()
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertDoesNotExist()
    }

    @Test
    fun noBannerOnTheOpenListByDefault() {
        items.seed(list("l1"), listOf(item("1", "Milk")))
        show()
        compose.waitForIdle()
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertDoesNotExist()
    }
}
