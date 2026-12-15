package dk.bjarkebjarke.tally.connectivity

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import dk.bjarkebjarke.tally.TallyTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-35 SYNC-01.4

/** M2-35 (SYNC-01, OQ-14; wireframe 06): the banner says that changes are sent later, en and da, with no count. */
@RunWith(RobolectricTestRunner::class)
class OfflineBannerTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "en")
    fun englishText() {
        compose.setContent { TallyTheme(false) { OfflineBanner() } }
        compose.onNodeWithText("Offline: changes are sent when you are online again").assertIsDisplayed()
        compose.onNodeWithTag(OFFLINE_BANNER_TAG).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da")
    fun danishText() {
        compose.setContent { TallyTheme(false) { OfflineBanner() } }
        compose.onNodeWithText("Offline: ændringer sendes, når du er online igen").assertIsDisplayed()
    }
}
