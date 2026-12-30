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
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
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
// trace: M3-25.6 ITEM-03.2

private const val FAMILY = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"

private fun named(length: Int) = "Havemøbler og hynder ".repeat(length).take(length - 1) + "Z"

/** Everyday names, and one of 200 characters. */
private val NAMES = listOf("Mælk", "Havremælk", "Smørrebrød", "Opvaskemiddel", named(200))

/** The fewest characters of a name that tell which item it is. */
private const val KEPT = 6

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
            // M3-25.6: the words of a move not taken back leave six characters of a name no room on three lines
            val most = if (part == "rækkefølgen er ændret") 4 else 3
            withClue(part) { lines(part) shouldBeLessThanOrEqual most }
            read(part) shouldContain name
        }
    }

    /** The name between » and « keeps [KEPT] of its characters, or all of a shorter one, from its start and end. */
    private fun assertNameKept(
        text: String,
        name: String,
    ) {
        val cut = text.substringAfter('»').substringBefore('«')
        if (cut == name) return
        val (start, end) = cut.split("…")
        name shouldStartWith start
        name shouldEndWith end
        (start.length + end.length) shouldBeGreaterThanOrEqual KEPT - 1 // a space at the cut is trimmed
    }

    // M3-25.6 (#1918): the words of this message leave a name almost no room on a narrow screen with large text
    private fun theNameOfAMoveNotTakenBackStaysRecognisable() {
        show()
        for (name in NAMES) {
            for (redo in listOf(false, true)) {
                for (scale in listOf(1f, 1.8f, 2f)) {
                    notice = OpenListNotice.Stepped(ItemStep.MovedSince(name), redo, n = 1)
                    fontScale = scale
                    compose.waitForIdle()
                    val text = shown("rækkefølgen")
                    withClue("$redo $scale: $text") {
                        assertNameKept(text, name)
                        lines("rækkefølgen") shouldBeLessThanOrEqual 4
                        (read("rækkefølgen") ?: text) shouldContain "»$name«"
                    }
                }
            }
        }
    }

    @Test // it takes four lines either way, so cutting the name would lose letters for nothing
    fun aNameIsWholeWhenThatTakesNoMoreLines() {
        show(OpenListNotice.Stepped(ItemStep.MovedSince("Opvaskemiddel"), redo = false, n = 1))
        shown("rækkefølgen") shouldContain "»Opvaskemiddel«"
        lines("rækkefølgen") shouldBeLessThanOrEqual 4
    }

    @Test
    @Config(qualifiers = "da-w320dp-h568dp-xhdpi")
    fun aNameStaysRecognisableAt320Dp() = theNameOfAMoveNotTakenBackStaysRecognisable()

    @Test
    @Config(qualifiers = "da-w340dp-h640dp-xhdpi")
    fun aNameStaysRecognisableAt340Dp() = theNameOfAMoveNotTakenBackStaysRecognisable()

    @Test
    fun aNameStaysRecognisableAt360Dp() = theNameOfAMoveNotTakenBackStaysRecognisable()

    @Test // ITEM-03.2: keeping more of a name must not take a fourth line from the message about a removal
    @Config(qualifiers = "da-w320dp-h568dp-xhdpi")
    fun theMessageAboutARemovedItemKeepsThreeLinesAt320Dp() {
        show()
        for (name in NAMES + "M".repeat(12) + "W".repeat(8) + FAMILY.repeat(80)) {
            for (scale in listOf(1f, 1.8f, 2f)) {
                notice = removed(name)
                fontScale = scale
                compose.waitForIdle()
                val text = shown("er fjernet")
                withClue("$scale: $text") {
                    if (name in NAMES) assertNameKept(text, name)
                    lines("er fjernet") shouldBeLessThanOrEqual 3
                }
                compose.onNodeWithText("Fortryd").assertIsDisplayed()
            }
        }
    }

    @Test // ITEM-03.2 on Lists, in a split screen so narrow that six characters of each name would take a fourth line
    @Config(qualifiers = "da-w240dp-h568dp-xhdpi")
    fun theMessageAboutAnItemRemovedFromAListKeepsThreeLines() {
        val name = FAMILY.repeat(30)
        show(OpenListNotice.ItemRemovedFrom(name, name))
        lines("er fjernet fra") shouldBeLessThanOrEqual 3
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
    fun aNameIsCutInTheMiddleButNeverBelowSixCharacters() {
        val names = listOf("abcdefghij", "kl")
        shortenedNames(names) { it.joinToString("").length <= 10 } shouldBe listOf("abcd…hij", "kl")
        shortenedNames(names) { false } shouldBe listOf("abc…hij", "kl")
        shortenedNames(names) { true } shouldBe names
        shortenedNames(listOf("abcdef")) { false } shouldBe listOf("abcdef")
        // the ellipsis would take as much room as the one character it replaces
        shortenedNames(listOf("abcdefg")) { false } shouldBe listOf("abcdefg")
        // a longer name may lose one character only, as the ellipsis gives it a place to wrap
        shortenedNames(listOf("abcdefghij")) { it.single().length <= 10 } shouldBe listOf("abcde…ghij")
    }
}
