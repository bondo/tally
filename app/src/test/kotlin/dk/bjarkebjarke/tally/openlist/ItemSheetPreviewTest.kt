package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import dk.bjarkebjarke.tally.TallyTheme
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-163.3

/** A static preview draws one frame: the sheet is on screen in it, while in the app it starts below and slides up. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp")
class ItemSheetPreviewTest {
    @get:Rule
    val compose = createComposeRule()

    private fun handleIsOnScreenAtTheFirstFrame(preview: Boolean): Boolean {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides preview) {
                TallyTheme { ItemSheet("Add item", onDismiss = {}) {} }
            }
        }
        return compose.onNodeWithTag(ItemSheetTags.HANDLE).getBoundsInRoot().top < SCREEN_HEIGHT
    }

    @Test
    fun aPreviewShowsTheSheetAtOnce() {
        handleIsOnScreenAtTheFirstFrame(preview = true).shouldBeTrue()
    }

    @Test
    fun theAppStartsTheSheetBelowTheScreen() {
        handleIsOnScreenAtTheFirstFrame(preview = false).shouldBeFalse()
    }

    private companion object {
        // The height of the screen in [Config]; the sheet's window fills it, its handle is near the sheet's top.
        val SCREEN_HEIGHT = 600.dp
    }
}
