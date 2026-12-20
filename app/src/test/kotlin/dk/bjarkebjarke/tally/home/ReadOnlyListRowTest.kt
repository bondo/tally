package dk.bjarkebjarke.tally.home

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-80.3 LIST-01.8

private val ROWS =
    listOf(
        ListRow("a", "New shape", Progress(1, 2), Sharing.Private, readOnly = true),
        ListRow("b", "Groceries", Progress(1, 2), Sharing.Private),
    )

/** M2-80.3 (LIST-01.8): the Lists screen marks a read-only list, still opens it, and marks no other. */
@RunWith(RobolectricTestRunner::class)
class ReadOnlyListRowTest {
    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<String>()

    private fun show() =
        compose.setContent {
            TallyTheme(false) {
                HomeScreenNoOps(state = ListsUiState.Loaded(ROWS), onOpenList = {
                    opened +=
                        it
                })
            }
        }

    @Test
    @Config(qualifiers = "en")
    fun onlyTheReadOnlyListIsMarkedAndItStillOpens() {
        show()
        compose.onAllNodesWithText("Read-only").assertCountEquals(1)
        compose.onNodeWithText("Read-only").assertIsDisplayed()
        compose.onNodeWithText("New shape").performClick()
        opened shouldBe listOf("a")
    }

    @Test
    @Config(qualifiers = "da")
    fun theMarkIsInDanish() {
        show()
        compose.onAllNodesWithText("Skrivebeskyttet").assertCountEquals(1)
    }
}
