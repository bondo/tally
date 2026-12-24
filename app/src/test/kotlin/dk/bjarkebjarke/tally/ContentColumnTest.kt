package dk.bjarkebjarke.tally

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.home.HOME_TAG
import dk.bjarkebjarke.tally.openlist.AddItemSheet
import dk.bjarkebjarke.tally.openlist.AddItemSheetActions
import dk.bjarkebjarke.tally.openlist.AddItemSheetState
import dk.bjarkebjarke.tally.openlist.ItemFieldsState
import dk.bjarkebjarke.tally.openlist.ItemSheetText
import dk.bjarkebjarke.tally.openlist.dispatchSideNavigationBar
import dk.bjarkebjarke.tally.start.StartUiState
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val SCREEN_TAG = "probe"
private const val COMPACT = "w360dp-h640dp-mdpi"
private const val MEDIUM = "w700dp-h900dp-mdpi"
private const val EXPANDED = "w1000dp-h700dp-land-mdpi"
private const val SIDEWAYS_PHONE = "w800dp-h360dp-land-mdpi"

// trace: M2-163.1
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ContentColumnTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun showHome() = compose.setContent { TallyAppNoOps(StartUiState.Ready(StartStep.Home)) }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    private fun shouldSpan(
        tag: String,
        left: Dp,
        width: Dp,
    ) {
        val bounds = bounds(tag)
        bounds.left shouldBe left
        (bounds.right - bounds.left) shouldBe width
    }

    @Test
    @Config(qualifiers = COMPACT)
    fun aCompactWindowUsesItsWholeWidth() {
        showHome()

        shouldSpan(HOME_TAG, left = 0.dp, width = 360.dp)
    }

    @Test
    @Config(qualifiers = MEDIUM)
    fun aMediumWindowCentresAColumnOf600() {
        showHome()

        shouldSpan(HOME_TAG, left = 50.dp, width = 600.dp)
    }

    @Test
    @Config(qualifiers = EXPANDED)
    fun anExpandedWindowCentresAColumnOf600() {
        showHome()

        shouldSpan(HOME_TAG, left = 200.dp, width = 600.dp)
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun theSignInStepOfASidewaysPhoneIsInTheColumn() {
        compose.setContent {
            TallyAppNoOps(StartUiState.Ready(StartStep.SignIn), signIn = { Probe {} })
        }

        shouldSpan(SCREEN_TAG, left = 100.dp, width = 600.dp)
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun aSideNavigationBarIsKeptOutOnceAndTheScreenDoesNotPadForItAgain() {
        WindowCompat.setDecorFitsSystemWindows(compose.activity.window, false)
        var endPadding = -1.dp
        compose.setContent {
            TallyAppNoOps(
                StartUiState.Ready(StartStep.SignIn),
                signIn = {
                    val direction = LocalLayoutDirection.current
                    Scaffold(Modifier.testTag(SCREEN_TAG)) { padding ->
                        endPadding = padding.calculateRightPadding(direction)
                    }
                },
            )
        }

        compose.runOnUiThread {
            val bars =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 0, BAR_DP, 0))
                    .build()
            ViewCompat.dispatchApplyWindowInsets(compose.activity.window.decorView, bars)
        }
        compose.waitForIdle()

        // Centred in the 752 dp beside the bar.
        shouldSpan(SCREEN_TAG, left = 76.dp, width = 600.dp)
        endPadding shouldBe 0.dp
    }

    @Test
    @Config(qualifiers = EXPANDED)
    fun aResizeWithoutARecreationKeepsWhatTheScreenRemembers() {
        // Guards against a layout that branches on size; a rotation recreates the activity (ConfigurationChangeTest).
        var width by mutableStateOf(360.dp)
        var remembered: Any? = null
        compose.setContent {
            TallyAppNoOps(
                StartUiState.Ready(StartStep.SignIn),
                modifier = Modifier.requiredWidth(width),
                signIn = { Probe { remembered = it } },
            )
        }
        compose.waitForIdle()
        val compact = remembered

        width = 900.dp
        compose.waitForIdle()

        (bounds(SCREEN_TAG).right - bounds(SCREEN_TAG).left) shouldBe 600.dp
        remembered shouldBeSameInstanceAs compact
    }

    @Test
    @Config(qualifiers = EXPANDED)
    fun theAddItemSheetIsNoWiderThanTheColumn() {
        showAddItemSheet()

        sheetWidth() shouldBe 600.dp
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun theAddItemSheetKeepsOutOfASideNavigationBarOnceAsTheScreensDo() {
        showAddItemSheet()

        compose.dispatchSideNavigationBar(BAR_DP)
        compose.waitForIdle()

        val sheet = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle))
        val bounds = sheet.getUnclippedBoundsInRoot()
        bounds.left shouldBe 76.dp
        bounds.right shouldBe 676.dp
        val field = compose.onAllNodes(hasSetTextAction())[0].getUnclippedBoundsInRoot()
        // The sheet's content does not pad for the bar again: the same space on both sides of the name field.
        bounds.right - field.right shouldBe field.left - bounds.left
    }

    @Test
    @Config(qualifiers = COMPACT)
    fun theAddItemSheetOfACompactWindowUsesItsWholeWidth() {
        showAddItemSheet()

        sheetWidth() shouldBe 360.dp
    }

    @Composable
    private fun Probe(onState: (Any) -> Unit) {
        onState(remember { Any() })
        Box(Modifier.fillMaxSize().testTag(SCREEN_TAG))
    }

    private fun showAddItemSheet() =
        compose.setContent {
            TallyTheme(false) {
                AddItemSheet(
                    AddItemSheetState(
                        ItemFieldsState(
                            ListKind.COLLECTION,
                            ItemSheetText("", "", ""),
                            null,
                            duplicateHint = false,
                            maxYear = 2076,
                        ),
                        listFull = false,
                        have = false,
                    ),
                    AddItemSheetActions({}, {}, {}, {}, {}, {}),
                )
            }
        }

    private fun sheetWidth(): Dp {
        val sheet =
            compose
                .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle))
                .getUnclippedBoundsInRoot()
        return sheet.right - sheet.left
    }

    private companion object {
        const val BAR_DP = 48
    }
}
