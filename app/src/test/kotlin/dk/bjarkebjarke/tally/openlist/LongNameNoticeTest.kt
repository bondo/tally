package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.home.ArchivedListsScreen
import dk.bjarkebjarke.tally.home.ListsUiState
import io.kotest.assertions.withClue
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldStartWith
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

private const val FAMILY = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"

private fun named(length: Int) = "Havemøbler og hynder ".repeat(length).take(length - 1) + "Z"

private fun removed(name: String) =
    OpenListNotice.Removed(ListItem("1", name, false, null, null, "sam", Instant.EPOCH, Instant.EPOCH, "sam"))

/** M2-388 (LT-06 of code review 5): a long name is shortened in the middle, so the message takes three lines. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "da-w360dp-h640dp-xhdpi")
class LongNameNoticeTest {
    @get:Rule
    val compose = createComposeRule()

    private var undone = 0
    private var dismissed = 0

    private fun show(
        notice: OpenListNotice,
        fontScale: Float,
    ) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            TallyTheme(false) { Notice(notice) }
        }
    }

    @Composable
    private fun Notice(notice: OpenListNotice) {
        val shared = remember { SnackbarHostState() }
        val notices = remember { SnackbarHostState() }
        Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { SnackbarHosts(shared, notices) }
        NoticeSnackbar(notices, notice, { undone++ }, { dismissed++ })
    }

    private fun message(part: String) = compose.onNodeWithText(part, substring = true, useUnmergedTree = true)

    /** The text drawn, which TalkBack does not read when the node has a description. */
    private fun shown(part: String): String =
        message(part)
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .single()
            .text

    private fun lines(part: String): Int {
        val layouts = mutableListOf<TextLayoutResult>()
        message(part)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        return layouts.single().lineCount
    }

    private fun read(part: String): String? =
        message(part)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription)
            ?.single()

    private fun removedFitsInThreeLines(
        length: Int,
        fontScale: Float,
    ) {
        val name = named(length)
        show(removed(name), fontScale)
        val text = shown("er fjernet")
        withClue(text) {
            lines("er fjernet") shouldBeLessThanOrEqual 3
            text shouldStartWith "»Ha"
            text shouldEndWith "Z« er fjernet"
            (read("er fjernet") ?: text) shouldBe "»$name« er fjernet"
        }
        message("er fjernet").assertIsDisplayed()
        compose.onNodeWithText("Fortryd").assertIsDisplayed()
        compose.onNode(hasContentDescription("Luk"), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun aNameOf20CharactersAt100Percent() = removedFitsInThreeLines(20, 1f)

    @Test
    fun aNameOf20CharactersAt130Percent() = removedFitsInThreeLines(20, 1.3f)

    @Test
    fun aNameOf20CharactersAt200Percent() = removedFitsInThreeLines(20, 2f)

    @Test
    fun aNameOf200CharactersAt100Percent() = removedFitsInThreeLines(200, 1f)

    @Test
    fun aNameOf200CharactersAt130Percent() = removedFitsInThreeLines(200, 1.3f)

    @Test
    fun aNameOf200CharactersAt200Percent() = removedFitsInThreeLines(200, 2f)

    @Test
    fun aShortNameStaysAsItIs() {
        show(removed("Mælk"), 1f)
        shown("er fjernet") shouldBe "»Mælk« er fjernet"
        read("er fjernet") shouldBe null
    }

    @Test
    fun undoAndDismissStillWorkOnAShortenedMessage() {
        show(removed(named(200)), 2f)
        compose.onNodeWithText("Fortryd").performClick()
        compose.waitForIdle()
        undone shouldBe 1
    }

    @Test
    fun theCloseButtonDismisses() {
        show(removed(named(200)), 2f)
        compose.onNodeWithContentDescription("Luk").performClick()
        compose.waitForIdle()
        dismissed shouldBe 1
    }

    @Test
    fun aNameOfEmojiIsNotCutInsideOne() {
        show(removed(FAMILY.repeat(80)), 2f)
        val text = shown("er fjernet")
        lines("er fjernet") shouldBeLessThanOrEqual 3
        val cut = text.removePrefix("»").removeSuffix("« er fjernet").split("…")
        cut.size shouldBe 2
        cut.forEach { half -> half shouldBe FAMILY.repeat(half.length / FAMILY.length) }
    }

    @Test
    fun theNamesOfAnItemAndOfItsListAreBothShortened() {
        val (item, list) = named(200) to named(100)
        show(OpenListNotice.ItemRemovedFrom(item, list), 2f)
        val text = shown("er fjernet fra")
        withClue(text) {
            lines("er fjernet fra") shouldBeLessThanOrEqual 3
            text shouldContain "« er fjernet fra Ha"
            text.count { it == '…' } shouldBe 2
            read("er fjernet fra") shouldBe "»$item« er fjernet fra $list"
        }
    }

    private fun showScreen(screen: @Composable (HomeNotice) -> Unit) =
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                TallyTheme(false) { screen(HomeNotice(OpenListNotice.ItemRemovedFrom(named(200), "Indkøb")) {}) }
            }
        }

    @Test
    fun theListsScreenShortensTheNameToo() {
        showScreen { HomeScreenNoOps(state = ListsUiState.Loaded(emptyList()), notice = it) }
        lines("er fjernet fra") shouldBeLessThanOrEqual 3
    }

    @Test
    fun theArchivedScreenShortensTheNameToo() {
        showScreen { ArchivedListsScreen(emptyList(), {}, {}, notice = it) }
        lines("er fjernet fra") shouldBeLessThanOrEqual 3
    }

    @Test
    fun aMessageThatIsTooLongWithoutItsNameStaysWhole() {
        val names = listOf("Havemøbler")
        shortenedNames(names) { false } shouldBe names
    }

    @Test
    fun theNameKeepsAsMuchOfItsStartAndItsEndAsFits() {
        val names = listOf("abcdefghij", "kl")
        shortenedNames(names) { it.joinToString("").length <= 8 } shouldBe listOf("abc…ij", "kl")
    }

    @Test
    fun aMessageThatIsNotAboutANameStaysAsItIs() {
        show(OpenListNotice.ChangesLost, 2f)
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription)).assertDoesNotExist()
    }
}
