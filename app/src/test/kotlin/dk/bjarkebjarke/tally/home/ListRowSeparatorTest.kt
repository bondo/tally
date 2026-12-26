package dk.bjarkebjarke.tally.home

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// trace: M2-304

private const val SCREEN = "w360dp-h640dp-xhdpi"

/**
 * M2-304 (#769): at 200 % font scale a row's second line wraps, and a dot goes with the part after it, so no line ends
 * in one. Native graphics, so that the text is as wide as on a screen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListRowSeparatorTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(
        row: ListRow,
        fontScale: Float = 2f,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent { TallyTheme(false) { HomeScreenNoOps(state = ListsUiState.Loaded(listOf(row))) } }
    }

    private fun text(text: String) = compose.onNodeWithText(text, useUnmergedTree = true)

    private fun separator(index: Int) = compose.onAllNodesWithTag(SEPARATOR_TAG, useUnmergedTree = true)[index]

    private fun SemanticsNodeInteraction.sharesALineWith(other: SemanticsNodeInteraction): Boolean {
        val mine = getUnclippedBoundsInRoot()
        val theirs = other.getUnclippedBoundsInRoot()
        return mine.top < theirs.bottom && theirs.top < mine.bottom
    }

    @Test
    @Config(qualifiers = "da-$SCREEN")
    fun theDotWrapsWithTheSharingText() {
        show(ListRow("a", "Christmas mobiles", Progress(12, 30), Sharing.Shared("Anna")))
        // Otherwise the line does not wrap, and the test shows nothing.
        text("12 af 30").sharesALineWith(text("Delt af Anna")) shouldBe false
        separator(0).sharesALineWith(text("Delt af Anna")).shouldBeTrue()
    }

    @Test
    @Config(qualifiers = "da-$SCREEN")
    fun theDotWrapsWithTheReadOnlyMark() {
        show(ListRow("a", "Christmas mobiles", Progress(1, 2), Sharing.Private, readOnly = true))
        text("Privat").sharesALineWith(text("Skrivebeskyttet")) shouldBe false
        separator(1).sharesALineWith(text("Skrivebeskyttet")).shouldBeTrue()
    }

    @Test
    @Config(qualifiers = "en-$SCREEN")
    fun aLineThatFitsKeepsItsDotBetweenTheTwoParts() {
        show(ListRow("a", "Christmas mobiles", Progress(1, 2), Sharing.Private), fontScale = 1f)
        separator(0).sharesALineWith(text("1 of 2")).shouldBeTrue()
        separator(0).sharesALineWith(text("Private")).shouldBeTrue()
    }

    /** What TalkBack reads of the row: the parts in order, without the dots. */
    @Test
    @Config(qualifiers = "da-$SCREEN")
    fun theRowIsReadWithoutTheDots() {
        show(ListRow("a", "Christmas mobiles", Progress(12, 30), Sharing.Shared("Anna"), readOnly = true))
        val node = compose.onNodeWithText("Christmas mobiles").fetchSemanticsNode()
        node.config.getOrNull(SemanticsProperties.Text)?.map { it.text } shouldBe
            listOf("Christmas mobiles", "12 af 30", "Delt af Anna", "Skrivebeskyttet")
        node.config.getOrNull(SemanticsProperties.ContentDescription) shouldBe null
    }
}
