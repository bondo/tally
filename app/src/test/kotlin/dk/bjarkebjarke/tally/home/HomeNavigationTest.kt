package dk.bjarkebjarke.tally.home

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyAppNoOps
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * M1-19.3 (Q1 A, #194): the home top bar's household icon opens the household screen, Back returns, a double tap on
 * Back (R1-04) and a recreated activity (R1-05) leave the app standing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class HomeNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val icon = context.getString(R.string.home_household)
    private val home = context.getString(R.string.lists_empty_title)

    private fun show(step: StartStep = StartStep.Home) =
        compose.setContent {
            TallyAppNoOps(StartUiState.Ready(step), household = { onBack -> Button(onBack) { Text(HOUSEHOLD) } })
        }

    @Test
    fun theHomeHasAHouseholdIconThatOpensTheHouseholdScreen() {
        show()
        compose.onNodeWithContentDescription(icon).assertHasClickAction().performClick()
        compose.onNodeWithText(HOUSEHOLD).assertExists()
        compose.onNodeWithText(home).assertDoesNotExist()
    }

    @Test
    fun backFromTheHouseholdScreenReturnsToTheHome() {
        show()
        compose.onNodeWithContentDescription(icon).performClick()
        compose.onNodeWithText(HOUSEHOLD).performClick() // the stub's Back
        compose.onNodeWithText(home).assertExists()
        compose.onNodeWithText(HOUSEHOLD).assertDoesNotExist()
    }

    /** R2-01: system Back (gesture or button), not the screen's own arrow, returns from the household screen. */
    @Test
    fun systemBackFromTheHouseholdScreenReturnsToTheHome() {
        show()
        compose.onNodeWithContentDescription(icon).performClick()
        compose.waitForIdle() // the household screen is on the stack, so its back handler is enabled
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText(home).assertExists()
        compose.onNodeWithText(HOUSEHOLD).assertDoesNotExist()
    }

    /** R1-04: the outgoing screen stays clickable while it leaves; a second Back must not pop the home too. */
    @Test
    fun aDoubleTapOnBackLeavesTheHomeOnTheStack() {
        compose.mainClock.autoAdvance = false
        show()
        compose.onNodeWithContentDescription(icon).performClick()
        compose.mainClock.advanceTimeBy(TRANSITION_MS)
        compose.onNodeWithText(HOUSEHOLD).performClick()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText(HOUSEHOLD).performClick() // still composed, drawn on top
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText(home).assertExists()
    }

    /** R1-05: a recreated activity (rotation, theme, language) keeps the household screen. */
    @Test
    fun theHouseholdScreenSurvivesARecreatedActivity() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            TallyAppNoOps(StartUiState.Ready(StartStep.Home), household = { onBack ->
                Button(onBack) { Text(HOUSEHOLD) }
            })
        }
        compose.onNodeWithContentDescription(icon).performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(HOUSEHOLD).assertExists()
    }

    /** M1-32.6 (wireframe 38): Account's "Go to household" opens the household screen; Back returns to the home. */
    @Test
    fun accountsGoToHouseholdOpensTheHouseholdScreenAndBackReturnsToTheHome() {
        compose.setContent {
            TallyAppNoOps(
                StartUiState.Ready(StartStep.Home),
                household = { onBack -> Button(onBack) { Text(HOUSEHOLD) } },
                account = { _, _, _, onHousehold -> Button(onHousehold) { Text("go to household stub") } },
            )
        }
        compose.onNodeWithContentDescription(context.getString(R.string.account_open)).performClick()
        compose.onNodeWithText("go to household stub").performClick()
        compose.onNodeWithText(HOUSEHOLD).assertExists()
        compose.onNodeWithText(HOUSEHOLD).performClick() // the stub's Back
        compose.onNodeWithText(home).assertExists()
    }

    @Test
    fun noOtherStepHasTheIcon() {
        show(StartStep.SignIn)
        compose.onNodeWithContentDescription(icon).assertDoesNotExist()
    }
}

private const val HOUSEHOLD = "household stub"
private const val TRANSITION_MS = 1_000L
