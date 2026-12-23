package dk.bjarkebjarke.tally.account

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.NoOpDeleteActions
import dk.bjarkebjarke.tally.NoOpExportActions
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.noOpAccountActions
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// trace: M2-181

/** What the Account rows draw: a leading icon (owner decision 7972141982 item 3) and titles that wrap (R1-01). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccountRowsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(fontScale: Float = 1f) =
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                TallyTheme(false) {
                    AccountScreen(
                        AccountUiState(AccountProfile("Sam Jensen", "sam@example.com", hasPassword = true)),
                        noOpAccountActions({}),
                        YourNameUiState("Sam Jensen"),
                        YourNameActions({}, {}, {}, {}),
                        deleteActions = NoOpDeleteActions,
                        exportActions = NoOpExportActions,
                        version = "1.0",
                    )
                }
            }
        }

    /** Whether anything is drawn where a row has its leading icon. */
    private fun hasLeadingIcon(title: String): Boolean {
        val row = compose.onNodeWithText(title).performScrollTo()
        val pixels = row.captureToImage().toPixelMap()
        val density = compose.density.density
        val left = (Sizes.screenGutter.value * density).toInt()
        val right = left + (Sizes.icon.value * density).toInt()
        val background = pixels[0, 0]
        return (left until right).any { x -> (0 until pixels.height).any { y -> pixels[x, y] != background } }
    }

    @Test
    @Config(qualifiers = "en-w360dp-h900dp-xhdpi")
    fun exportAndPrivacyHaveALeadingIconLikeTheOtherRows() {
        show()
        hasLeadingIcon("Sign out") shouldBe true
        hasLeadingIcon("Export lists") shouldBe true
        hasLeadingIcon("Privacy policy") shouldBe true
    }

    /** The text each line of [title] starts with, to the end of the title. */
    private fun lineStarts(title: String): List<String> {
        val layouts = mutableListOf<TextLayoutResult>()
        compose
            .onNodeWithText(title, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        val layout = layouts.single()
        return (0 until layout.lineCount).map { title.substring(layout.getLineStart(it)) }
    }

    @Test
    @Config(qualifiers = "da-w360dp-h640dp-xhdpi")
    fun aLongDanishWordBreaksBetweenItsPartsAtTwiceTheFontSize() {
        show(fontScale = 2f)
        lineStarts("Send nedbrudsrapporter") shouldContain "rapporter"
    }

    @Test
    @Config(qualifiers = "da-w320dp-h640dp-xhdpi")
    fun theTwoStepTitleBreaksAtASyllableOnASmallPhone() {
        show(fontScale = 2f)
        lineStarts("Slå totrinsbekræftelse til") shouldContain "telse til"
    }
}
