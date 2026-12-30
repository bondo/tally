package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.HomeScreenNoOps
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.RefusedStep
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

// trace: M2-388 ITEM-03.2
// trace: M3-28 ITEM-06.3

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
    private var notice by mutableStateOf<OpenListNotice>(OpenListNotice.ChangesLost)
    private var fontScale by mutableFloatStateOf(1f)

    private fun show(
        first: OpenListNotice = OpenListNotice.ChangesLost,
        scale: Float = 2f,
    ) {
        notice = first
        fontScale = scale
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                TallyTheme(false) { Notice(notice) }
            }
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

    private fun config(part: String) = message(part).fetchSemanticsNode().config

    private fun shown(part: String) = config(part)[SemanticsProperties.Text].single().text

    private fun read(part: String) = config(part).getOrNull(SemanticsProperties.ContentDescription)?.single()

    private fun layout(part: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        config(part)[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single()
    }

    private fun lines(part: String) = layout(part).lineCount

    @Test
    fun aNameOf20Or200CharactersFitsInThreeLinesAtEveryTextSize() {
        show()
        for (length in listOf(20, 200)) {
            for (scale in listOf(1f, 1.3f, 2f)) {
                val name = named(length)
                notice = removed(name)
                fontScale = scale
                compose.waitForIdle()
                val text = shown("er fjernet")
                withClue("$scale: $text") {
                    lines("er fjernet") shouldBeLessThanOrEqual 3
                    text shouldStartWith "»Ha"
                    text shouldEndWith "Z« er fjernet"
                    (read("er fjernet") ?: text) shouldBe "»$name« er fjernet"
                }
                compose.onNodeWithText("Fortryd").assertIsDisplayed()
                compose.onNodeWithContentDescription("Luk", useUnmergedTree = true).assertIsDisplayed()
            }
        }
    }

    @Test
    fun everyOtherMessageWithANameFitsInThreeLinesToo() {
        val name = named(200)
        show()
        listOf(
            OpenListNotice.ItemRemovedFrom(name, name) to "er fjernet fra",
            OpenListNotice.MoreItemsRemoved(2, name) to "andre ting",
            OpenListNotice.ListArchived("l1", name) to "er flyttet til",
            OpenListNotice.NamedListFull(name) to "er fuld",
            OpenListNotice.ItemsNotAddedTo(2, name) to "ikke tilføjet",
            OpenListNotice.NotStepped(RefusedStep(name, redo = false)) to "Ikke fortrudt",
            OpenListNotice.Stepped(ItemStep.ChangedSince(name), redo = true, n = 1) to "Ikke gentaget",
            OpenListNotice.Stepped(ItemStep.MovedSince(name), redo = true, n = 2) to "rækkefølgen er ændret",
        ).forEach { (next, part) ->
            notice = next
            compose.waitForIdle()
            withClue(part) { lines(part) shouldBeLessThanOrEqual 3 }
            read(part) shouldContain name
        }
    }

    @Test // M3-28: the skipped line comes on top of the three, or no name could be short enough at 200 %
    fun aLongNameIsShortenedAboveTheLineOfSkippedChangesToo() {
        val (old, new) = named(200) to named(85)
        val rename = ItemStep.Done(HistoryChange.Edit(ItemFields(new), ItemFields(old)), new)
        val skipped = "30 ændringer sprunget over: det samme er ændret senere"
        show(OpenListNotice.Stepped(ItemStep.Skipped(30, rename), redo = false, n = 1))
        for (scale in listOf(1f, 1.3f, 2f)) {
            fontScale = scale
            compose.waitForIdle()
            val text = shown("Fortrudt")
            withClue("$scale: $text") {
                layout("Fortrudt").getLineForOffset(text.indexOf('\n')) shouldBeLessThanOrEqual 2
                text shouldEndWith "Z«\n$skipped"
                read("Fortrudt") shouldBe "Fortrudt: »$old« omdøbt til »$new«\n$skipped"
            }
        }
    }

    @Test
    fun aShortNameAndAMessageWithoutOneStayAsTheyAre() {
        show(removed("Mælk"))
        shown("er fjernet") shouldBe "»Mælk« er fjernet"
        read("er fjernet") shouldBe null
        notice = OpenListNotice.ChangesLost
        compose.waitForIdle()
        compose.onNodeWithText("Nogle ændringer kunne ikke gemmes").assertIsDisplayed()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription)).assertDoesNotExist()
    }

    // trace: M2-375 SYNC-01.6
    @Test // LANG-01: it has no name to shorten, so it is shown whole, on as many lines as it takes
    fun theMessageOfAFullPhoneIsNotCutAtAnyTextSize() {
        show(OpenListNotice.OutOfStorage)
        for (scale in listOf(1f, 1.3f, 2f)) {
            fontScale = scale
            compose.waitForIdle()
            compose
                .onNodeWithText(
                    "Din telefon har ikke mere lagerplads. Ændringen blev ikke gemt.",
                ).assertIsDisplayed()
            withClue(scale) { layout("lagerplads").hasVisualOverflow shouldBe false }
        }
    }

    @Test
    fun closeAndUndoStillWorkOnAShortenedMessage() {
        show(removed(named(200)))
        compose.onNodeWithContentDescription("Luk").performClick()
        compose.waitForIdle()
        dismissed shouldBe 1
        notice = removed(named(100))
        compose.waitForIdle()
        compose.onNodeWithText("Fortryd").performClick()
        compose.waitForIdle()
        undone shouldBe 1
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
        showScreen { ArchivedListsScreen(emptyList(), {}, {}, {}, notice = it) }
        lines("er fjernet fra") shouldBeLessThanOrEqual 3
    }

    @Test
    fun aNameIsCutInTheMiddleUnlessTheMessageIsTooLongWithoutIt() {
        val names = listOf("abcdefghij", "kl")
        shortenedNames(names) { it.joinToString("").length <= 8 } shouldBe listOf("abc…ij", "kl")
        shortenedNames(names) { false } shouldBe names
    }
}
