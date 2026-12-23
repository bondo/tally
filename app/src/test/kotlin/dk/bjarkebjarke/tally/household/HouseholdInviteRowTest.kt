package dk.bjarkebjarke.tally.household

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.noOpHouseholdActions
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** M1-143.1 (R1-02 of PR #1104): the invite row's label never breaks inside a word, also in Danish at 200 % (PLAN). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HouseholdInviteRowTest {
    @get:Rule
    val compose = createComposeRule()

    private val live =
        HouseholdUiState(
            loaded = true,
            myUid = "sam",
            householdId = "h1",
            household = HouseholdState.Live("Vestergade 12", "sam"),
            members = listOf(HouseholdMember("sam", "Sam Jensen")),
            invites = listOf(InviteRow("K7P2QX", 6)),
        )

    private fun lineCount(fontScale: Float): Int {
        compose.setContent {
            val density = Density(LocalDensity.current.density, fontScale = fontScale)
            CompositionLocalProvider(LocalDensity provides density) {
                TallyTheme(false) { HouseholdScreen(live, noOpHouseholdActions()) }
            }
        }
        val results = mutableListOf<TextLayoutResult>()
        compose
            .onNodeWithText("Invitationslink")
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(results) shouldBe true
        return results.single().lineCount
    }

    @Test
    @Config(qualifiers = "da-w360dp-h640dp-xhdpi")
    fun danishLabelStaysOnOneLineAt200Percent() {
        lineCount(2f) shouldBe 1
    }

    @Test
    @Config(qualifiers = "da-w360dp-h640dp-xhdpi")
    fun danishLabelStaysOnOneLineAt100Percent() {
        lineCount(1f) shouldBe 1
    }

    // R2-01: 1.5 is a standard Android step and a narrow 320 dp screen breaks earlier than the 360 dp one.
    @Test
    @Config(qualifiers = "da-w360dp-h640dp-xhdpi")
    fun danishLabelStaysOnOneLineAt150Percent() {
        lineCount(1.5f) shouldBe 1
    }

    @Test
    @Config(qualifiers = "da-w320dp-h568dp-xhdpi")
    fun danishLabelStaysOnOneLineAt130PercentOnANarrowScreen() {
        lineCount(1.3f) shouldBe 1
    }
}
