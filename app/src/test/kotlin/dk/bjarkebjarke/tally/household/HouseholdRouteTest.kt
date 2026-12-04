package dk.bjarkebjarke.tally.household

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M1-19.2 (R1-01): the route wires Back to the caller and the name and Create to the view model. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class HouseholdRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val households = FakeHouseholds()
    private var back = 0

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun show() =
        compose.setContent {
            val viewModel =
                HouseholdViewModel(FakeCurrentMembership(), households, FakeHouseholdDetails(), FakeConnectivity())
            TallyTheme(false) { HouseholdRoute(viewModel, onBack = { back++ }) }
        }

    @Test
    fun theNameAndCreateGoToTheViewModelAndNothingGoesBack() {
        show()
        compose.onNodeWithText("Household name").performTextInput("Vestergade 12")
        compose.onNodeWithTag(CREATE_HOUSEHOLD_BUTTON_TAG).performClick()
        households.created shouldBe listOf("Vestergade 12")
        back shouldBe 0
    }

    @Test
    fun backGoesToTheCallerAndCreatesNothing() {
        show()
        compose.onNodeWithContentDescription("Back").performClick()
        back shouldBe 1
        households.created shouldBe emptyList()
    }
}
