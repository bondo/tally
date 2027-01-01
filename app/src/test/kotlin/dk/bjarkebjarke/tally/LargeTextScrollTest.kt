package dk.bjarkebjarke.tally

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.home.ListsUiState
import dk.bjarkebjarke.tally.signin.SignInScreen
import dk.bjarkebjarke.tally.signin.SignInUiState
import dk.bjarkebjarke.tally.update.UpdateScreen
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// trace: M2-130 LIST-01.3

private const val SMALL_PHONE = "da-w320dp-h568dp-xhdpi"
private const val PHONE = "da-w360dp-h640dp-xhdpi"

// The text fits above the button here, but not when it is centred in the whole screen.
private const val JUST_FITS = "da-w360dp-h580dp-xhdpi"
private const val LANDSCAPE = "da-w640dp-h360dp-land-xhdpi"
private const val LISTS_BODY = "Lav en liste over det"
private const val LISTS_TITLE = "Ingen lister endnu"
private const val SIGN_IN_NOTE = "Dine lister gemmes"
private const val UPDATE_NOTE = "Åbner Tally"

/** M2-130 (review U-05): at 200 % Danish text the last line of these screens can be scrolled into full view. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LargeTextScrollTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(
        fontScale: Float,
        content: @Composable () -> Unit,
    ) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            TallyTheme(false, content)
        }
    }

    private fun lists(
        fontScale: Float = 2f,
        banner: BannerState = BannerState.None,
    ) = show(fontScale) { HomeScreenNoOps(state = ListsUiState.Loaded(emptyList(), banner = banner)) }

    private fun signIn(fontScale: Float = 2f) =
        show(fontScale) { SignInScreen(SignInUiState(), {}, {}, {}, googleEnabled = true) }

    private fun update(fontScale: Float = 2f) = show(fontScale) { UpdateScreen() }

    private fun node(text: String) = compose.onNodeWithText(text, substring = true)

    // from the middle: the offline bar lies over the bottom (M2-412.2.1)
    private fun scrollToEnd() =
        repeat(SWIPES) { compose.onRoot().performTouchInput { swipeUp(startY = centerY, endY = top) } }

    /** All of the text's lines are laid out and none is clipped by a parent or the screen's edge. */
    private fun SemanticsNodeInteraction.shouldBeWhole() {
        val node = fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        // boundsInRoot is clipped, so a text that is squeezed or partly off screen is shorter than its lines.
        layouts.single().multiParagraph.height shouldBeLessThanOrEqual node.boundsInRoot.height + 1
    }

    private fun listsBodyClearsTheButton(banner: BannerState) {
        lists(banner = banner)
        node(LISTS_TITLE).shouldBeWhole()
        scrollToEnd()
        node(LISTS_BODY).shouldBeWhole()
        val body = node(LISTS_BODY).fetchSemanticsNode().boundsInRoot
        val button = node("Opret liste").fetchSemanticsNode().boundsInRoot
        body.bottom shouldBeLessThanOrEqual button.top
    }

    private fun lastLineScrollsIntoView(text: String) {
        scrollToEnd()
        node(text).shouldBeWhole()
    }

    private fun nothingScrolls() =
        compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().forEach {
            it.config[SemanticsProperties.VerticalScrollAxisRange].maxValue() shouldBe 0f
        }

    @Test
    @Config(qualifiers = PHONE)
    fun emptyListsOfflineOnAPhone() = listsBodyClearsTheButton(BannerState.Offline)

    @Test
    @Config(qualifiers = SMALL_PHONE)
    fun emptyListsOnASmallPhone() = listsBodyClearsTheButton(BannerState.None)

    @Test
    @Config(qualifiers = LANDSCAPE)
    fun emptyListsInLandscape() = listsBodyClearsTheButton(BannerState.None)

    @Test
    @Config(qualifiers = JUST_FITS)
    fun emptyListsTextThatFitsAboveTheButtonStartsClearOfIt() {
        lists()
        node(LISTS_BODY).shouldBeWhole()
        val body = node(LISTS_BODY).fetchSemanticsNode().boundsInRoot
        val button = node("Opret liste").fetchSemanticsNode().boundsInRoot
        body.bottom shouldBeLessThanOrEqual button.top
    }

    @Test
    @Config(qualifiers = SMALL_PHONE)
    fun signInOnASmallPhone() {
        signIn()
        lastLineScrollsIntoView(SIGN_IN_NOTE)
    }

    @Test
    @Config(qualifiers = LANDSCAPE)
    fun signInInLandscape() {
        signIn()
        lastLineScrollsIntoView(SIGN_IN_NOTE)
    }

    @Test
    @Config(qualifiers = SMALL_PHONE)
    fun updateOnASmallPhone() {
        update()
        lastLineScrollsIntoView(UPDATE_NOTE)
    }

    @Test
    @Config(qualifiers = LANDSCAPE)
    fun updateInLandscape() {
        update()
        lastLineScrollsIntoView(UPDATE_NOTE)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun emptyListsAtNormalTextDoNotScroll() {
        lists(fontScale = 1f, banner = BannerState.Offline)
        nothingScrolls()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun signInAtNormalTextDoesNotScroll() {
        signIn(fontScale = 1f)
        nothingScrolls()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun updateAtNormalTextDoesNotScroll() {
        update(fontScale = 1f)
        nothingScrolls()
    }

    private companion object {
        const val SWIPES = 5
    }
}
