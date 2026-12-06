package dk.bjarkebjarke.tally.join

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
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

private const val CODE = "Kq3ZtW9xLm2RbV7nPc4D_Zx8Qw1Er5Ty3Ui7Op9As2D"
private const val OTHER = "Zx8Qw1Er5Ty3Ui7Op9As2DKq3ZtW9xLm2RbV7nPc4D_"

/** M1-202: the route opens its view model on the link's code, and a finished join closes the screen once. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class JoinRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val households = FakeHouseholds(FakeCurrentMembership())
    private val viewModel by lazy { JoinViewModel(FakeCurrentMembership(), households, FakeConnectivity()) }
    private var code by mutableStateOf(CODE)
    private var closed = 0

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun show() = compose.setContent { TallyTheme(false) { JoinRoute(viewModel, code, { closed++ }) } }

    @Test
    fun theInviteOfTheCodeIsReadAndANewCodeIsReadToo() {
        show()
        compose.waitForIdle()
        households.looked shouldBe listOf(CODE)
        code = OTHER
        compose.waitForIdle()
        households.looked shouldBe listOf(CODE, OTHER)
    }

    @Test
    fun aFinishedJoinClosesTheScreenOnce() {
        show()
        compose.waitForIdle()
        closed shouldBe 0
        viewModel.confirm()
        compose.waitForIdle()
        closed shouldBe 1
    }
}
