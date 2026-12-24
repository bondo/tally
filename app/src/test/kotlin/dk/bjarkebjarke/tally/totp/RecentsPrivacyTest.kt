package dk.bjarkebjarke.tally.totp

import android.app.Activity
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.TotpSecret
import dk.bjarkebjarke.tally.domain.session.TotpSetup
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.FakeTotpMultiFactor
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

// trace: M2-201

/** The activity's last answer to "may Recents keep a picture"; null while nobody has asked. */
class RecentsActivity : Activity() {
    var recentsPicture: Boolean? = null
        private set

    override fun setRecentsScreenshotEnabled(enabled: Boolean) {
        recentsPicture = enabled
    }

    val secure: Boolean get() = window.attributes.flags and FLAG_SECURE != 0
}

/**
 * M2-201 (#1312): the setup step's QR code and key stay out of the Recents picture. Android 13 and later has a switch
 * for that picture alone, so screenshots keep working; before it, only the secure window does it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class RecentsPrivacyTest {
    @get:Rule
    val compose = createComposeRule()

    private val activity = Robolectric.buildActivity(RecentsActivity::class.java).create().get()
    private val factor = FakeTotpMultiFactor(TotpSetup(TotpSecret.parse("JBSWY3DPEHPK3PXP")!!, "ann@example.com"))
    private var shown by mutableStateOf(true)

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun show(content: @Composable () -> Unit) =
        compose.setContent {
            CompositionLocalProvider(LocalActivity provides activity) { TallyTheme(false) { if (shown) content() } }
        }

    private fun showRoute() {
        val viewModel =
            TotpEnrolViewModel(
                factor,
                TotpKeyNote(),
                FakeSessionState(),
            ) { AccountProfile("Ann", "ann@example.com", true) }
        show { TotpEnrolRoute(viewModel, {}, {}, {}, {}) }
    }

    private fun continueToSetup() {
        compose.onNodeWithText("Continue").performClick()
        compose.waitForIdle()
    }

    private fun leave() {
        shown = false
        compose.waitForIdle()
    }

    @Test
    fun theWarningStepLeavesTheWindowAlone() {
        showRoute()
        compose.waitForIdle()
        activity.recentsPicture shouldBe null
        activity.secure shouldBe false
    }

    @Test
    fun theSetupStepStaysOutOfRecentsAndScreenshotsKeepWorking() {
        showRoute()
        continueToSetup()
        activity.recentsPicture shouldBe false
        activity.secure shouldBe false
    }

    @Test
    fun leavingTheSetupStepGivesRecentsItsPictureBack() {
        showRoute()
        continueToSetup()
        leave()
        activity.recentsPicture shouldBe true
    }

    @Test
    fun beforeAndroid13TheWindowIsSecureWhileShown() {
        show { KeepOutOfRecents(sdk = 32) }
        compose.waitForIdle()
        activity.secure shouldBe true
        activity.recentsPicture shouldBe null
        leave()
        activity.secure shouldBe false
    }

    @Test
    fun fromAndroid13OnTheWindowIsNeverSecure() {
        show { KeepOutOfRecents(sdk = 33) }
        compose.waitForIdle()
        activity.secure shouldBe false
        activity.recentsPicture shouldBe false
    }
}
