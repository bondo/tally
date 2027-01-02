package dk.bjarkebjarke.tally

import android.content.ComponentName
import android.content.Context
import android.util.TypedValue
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.account.DeleteAccountUiState
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.start.StartUiState
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import androidx.core.splashscreen.R as SplashR

// trace: M2-47

/** M2-47 (#713 fix 3): the system splash stays over the start's Loading state, with a ceiling. */
@RunWith(RobolectricTestRunner::class)
class SplashHoldTest {
    private var state: StartUiState = StartUiState.Loading
    private var time = 5_000L

    /** A real activity with the splash held, and whether its next frame is held back. */
    private fun held(): () -> Boolean {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java)
        controller.get().setTheme(R.style.Theme_Tally_Starting)
        val splash = controller.get().installSplashScreen()
        val activity = controller.setup().get()
        splash.holdWhileLoading({ state }, { time })
        val content = activity.findViewById<View>(android.R.id.content)
        return { content.viewTreeObserver.dispatchOnPreDraw() }
    }

    @Test
    fun holdsWhileTheStartIsLoading() {
        held()() shouldBe true
    }

    @Test
    fun releasesOnceTheStartIsReady() {
        val holds = held()
        state = StartUiState.Ready(StartStep.SignIn)
        holds() shouldBe false
    }

    @Test
    fun releasesForTheFinishOfADeletion() {
        val holds = held()
        state = StartUiState.FinishDeletion(DeleteAccountUiState())
        holds() shouldBe false
    }

    // trace: M3-13.3.1.1
    @Test
    fun releasesOnceTheStartSaysThatADeletionGoesOn() {
        val holds = held()
        state = StartUiState.Deleting
        holds() shouldBe false
    }

    @Test
    fun releasesAtTheCeilingWhileStillLoading() {
        val holds = held()
        time += SPLASH_CEILING_MS - 1
        holds() shouldBe true
        time += 1
        holds() shouldBe false
    }

    @Test
    fun theActivityStartsWithTheSplashTheme() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val activity = context.packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0)
        activity.theme shouldBe R.style.Theme_Tally_Starting
    }

    @Test
    fun theSplashHandsOverToTheAppsThemeAndSurfaceInLight() {
        splashBackground() shouldBe colorSchemeFor(false).surface
        splashAttr(SplashR.attr.postSplashScreenTheme).resourceId shouldBe R.style.Theme_Tally
    }

    @Test
    fun theSplashHasTheDarkSurfaceAtNight() {
        RuntimeEnvironment.setQualifiers("+night")
        splashBackground() shouldBe colorSchemeFor(true).surface
    }

    /** Without the icon's ground the white launcher shape is all but invisible on the light surface. */
    @Test
    fun theSplashIconStandsOnTheLauncherGround() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        splashAttr(android.R.attr.windowSplashScreenIconBackgroundColor).data shouldBe
            context.getColor(R.color.launcher_ground)
    }

    private fun splashAttr(attr: Int): TypedValue {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val theme = context.resources.newTheme()
        theme.applyStyle(R.style.Theme_Tally_Starting, true)
        return TypedValue().also { theme.resolveAttribute(attr, it, true) }
    }

    private fun splashBackground(): Color = Color(splashAttr(SplashR.attr.windowSplashScreenBackground).data)
}
