package dk.bjarkebjarke.tally

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.openlist.OpenListRoute
import dk.bjarkebjarke.tally.openlist.OpenListViewModel
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.Instant

// trace: M2-160

/**
 * M2-160 (#896): the real [rememberConfigurationChange], read as a route reads it, when it leaves the composition.
 * OpenListRouteTest injects the value, and TotpEnrolRecreationTest sees the flag only through the view model.
 * The last test leaves [OpenListRoute] its default, so it sees that the route is wired to it.
 */
@RunWith(RobolectricTestRunner::class)
class ConfigurationChangeTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    private var shown by mutableStateOf(true)
    private val readOnLeave = mutableListOf<Boolean>()

    @After
    fun closeActivity() = controller.close()

    private fun showScreen() {
        controller.setup().get().setContent {
            if (shown) {
                val changingConfigurations = rememberConfigurationChange()
                DisposableEffect(Unit) { onDispose { readOnLeave += changingConfigurations() } }
            }
        }
        compose.waitForIdle()
        readOnLeave shouldBe emptyList()
    }

    @Test
    fun aRecreationForAConfigurationChangeReadsTrue() {
        showScreen()
        val first = controller.get()
        RuntimeEnvironment.setQualifiers("+land")
        controller.configurationChange()
        compose.waitForIdle()
        controller.get() shouldNotBeSameInstanceAs first
        readOnLeave shouldBe listOf(true)
    }

    @Test
    fun theOpenListAndItsSheetStayThroughAConfigurationChange() {
        val items = FakeItems("sam")
        items.seed(TallyList("l1", ListKind.PLAIN, "Indkøb", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0))
        val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
        val model = OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails()) { 9_000L }
        val sheet = ItemSheetViewModel(items, { 9_000L }, SavedStateHandle())
        controller.setup().get().setContent {
            TallyTheme(false) {
                OpenListRoute(model, "l1", sheet, onBack = {}, onRename = {}, onDelete = {
                    _,
                    _,
                    ->
                }, onShare = { _, _ -> })
            }
        }
        compose.waitForIdle()
        sheet.openAdd("l1", ListKind.PLAIN, emptyList())
        compose.waitForIdle()
        RuntimeEnvironment.setQualifiers("+land")
        controller.configurationChange()
        compose.waitForIdle()
        model.shows("l1") shouldBe true
        sheet.uiState.value.target shouldNotBe null
    }

    @Test
    fun leavingTheScreenReadsFalse() {
        showScreen()
        shown = false
        compose.waitForIdle()
        readOnLeave shouldBe listOf(false)
    }

    @Test
    fun finishingTheActivityReadsFalse() {
        showScreen()
        controller.get().finish()
        controller.pause().stop().destroy()
        compose.waitForIdle()
        readOnLeave shouldBe listOf(false)
    }
}
