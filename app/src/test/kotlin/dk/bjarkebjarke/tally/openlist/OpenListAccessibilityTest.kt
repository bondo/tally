package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dk.bjarkebjarke.tally.OpenListScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

private val ROWS =
    (1..20).map { ListItem("$it", "Ting $it", false, null, null, "u", Instant.EPOCH, Instant.EPOCH, "u") }

private fun state(
    rows: List<ListItem> = ROWS,
    filter: ItemFilter = ItemFilter.ALL,
) = OpenListUiState.Loaded(
    "Indkøb",
    ListKind.PLAIN,
    Progress(0, ROWS.size),
    Sharing.Private,
    rows,
    filter = filter,
    empty = false,
    mine = true,
)

/** M2-313 (issue #1207, A-09): what TalkBack is told on the open list. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpenListAccessibilityTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(state: OpenListUiState) = compose.setContent { TallyTheme(false) { OpenListScreenNoOps(state) } }

    private fun announced(text: String) =
        compose
            .onNodeWithText(text)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

    // trace: M2-313 ITEM-05.6
    @Test
    @Config(qualifiers = "da")
    fun nothingMissingIsReadOut() {
        show(state(emptyList(), ItemFilter.MISSING))
        announced("Du har dem alle")
    }

    @Test
    @Config(qualifiers = "en")
    fun nothingHadIsReadOut() {
        show(state(emptyList(), ItemFilter.HAVE))
        announced("You don't have any of these yet")
    }
}
