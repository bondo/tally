package dk.bjarkebjarke.tally.openlist

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.height
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.itemsheet.ItemSheetViewModel
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItemOrders
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

// trace: M2-270.10.1.2 ITEM-08.4

/** M2-270.10.1.2 goldens of a row held by its handle (wireframe 79), its finger still on the screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DragRowsScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val items = FakeItems("sam")
    private val orders = FakeItemOrders()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val model =
        OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails(), OpenListWork(orders = orders)) {
            9_000L
        }
    private val sheet = ItemSheetViewModel(items, { 9_000L }, SavedStateHandle())

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishLight() = capture("Dragging_en_light.png", "Move Coffee", dark = false)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDark() = capture("Dragging_en_dark.png", "Move Coffee", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLight() = capture("Dragging_da_light.png", "Flyt Coffee", dark = false)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishDark() = capture("Dragging_da_dark.png", "Flyt Coffee", dark = true)

    @Test
    @Config(qualifiers = "da-$DEVICE")
    fun danishLight200() = capture("Dragging_da_light_font200.png", "Flyt Coffee", dark = false, FONT_200)

    @Test
    @Config(qualifiers = "en-$DEVICE")
    fun englishDark200() = capture("Dragging_en_dark_font200.png", "Move Coffee", dark = true, FONT_200)

    private fun capture(
        fileName: String,
        handle: String,
        dark: Boolean,
        fontScale: Float? = null,
    ) {
        seed()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale ?: 1f)) {
                TallyTheme(dark) {
                    OpenListRoute(
                        model,
                        "l1",
                        sheet,
                        {},
                        {},
                        { _, _ -> },
                        { _, _ -> },
                        changingConfigurations = { true },
                    )
                }
            }
        }
        compose.waitForIdle()
        // The finger moves Coffee two and a half rows up; the row follows a little less far (touch slop)
        val node = compose.onNodeWithContentDescription(handle)
        val by = with(compose.density) { (node.getBoundsInRoot().height * ROWS_UP).toPx() }
        node.performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(0f, -by / STEPS)) }
        }
        compose.waitForIdle()
        compose.onRoot().captureGolden(fileName)
    }

    private fun seed() {
        val rows =
            listOf("Rye bread", "Bread", "Bananas", "Milk", "Cheese", "Coffee", "Butter", "Eggs")
                .mapIndexed { at, name -> item(name, at + 1L, have = name == "Bread" || name == "Milk") }
        val list =
            TallyList(
                "l1",
                ListKind.PLAIN,
                "Indkøb",
                "sam",
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                rows.size,
                rows.count { it.have },
                sort = ItemOrder.HAND,
            )
        items.seed(list, rows)
        orders.seed("l1", OpenOrder.ByHand(HandOrder(rows.map { it.id }, emptyMap())))
    }

    private fun item(
        name: String,
        at: Long,
        have: Boolean,
    ) = ListItem(name, name, have, null, null, "sam", Instant.ofEpochSecond(at), Instant.ofEpochSecond(at), "sam")

    private companion object {
        const val DEVICE = "w360dp-h640dp-xhdpi"
        const val FONT_200 = 2f
        const val ROWS_UP = 2.5f
        const val STEPS = 20
    }
}
