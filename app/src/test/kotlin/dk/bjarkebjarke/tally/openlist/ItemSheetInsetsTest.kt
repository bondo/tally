package dk.bjarkebjarke.tally.openlist

import android.app.Activity
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Bug #958: the add and edit sheets follow the keyboard inside the sheet's own movement: the content is lifted by the
 * IME inset as it animates, not moved once the keyboard has finished.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ItemSheetInsetsTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var host: View

    private fun show() =
        compose.setContent {
            host = LocalView.current
            (host.context as Activity).window.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
            Box(Modifier.fillMaxSize(), Alignment.BottomStart) {
                Box(
                    Modifier
                        .itemSheetInsets()
                        .fillMaxWidth()
                        .height(40.dp)
                        .testTag("content"),
                )
            }
        }

    private fun insets(
        ime: Int,
        navigationBar: Int,
    ) = compose.runOnIdle {
        val all =
            WindowInsetsCompat
                .Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, ime))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navigationBar))
                .setVisible(WindowInsetsCompat.Type.ime(), ime > 0)
                .build()
        ViewCompat.dispatchApplyWindowInsets(host, all)
    }

    private fun contentBottom() = compose.onNodeWithTag("content").getBoundsInRoot().bottom

    @Test
    fun theContentSitsAboveTheKeyboardWhenItIsShown() {
        show()
        compose.waitForIdle()
        val rest = contentBottom()
        insets(ime = 300, navigationBar = 48)
        compose.waitForIdle()
        val density = compose.density.density
        (rest - contentBottom()).value shouldBe (300 / density).plusOrMinus(0.01f)
    }

    @Test
    fun theContentKeepsClearOfTheNavigationBarWithoutTheKeyboard() {
        show()
        compose.waitForIdle()
        val rest = contentBottom()
        insets(ime = 0, navigationBar = 48)
        compose.waitForIdle()
        (rest - contentBottom()).value shouldBe (48 / compose.density.density).plusOrMinus(0.01f)
    }
}
