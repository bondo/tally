package dk.bjarkebjarke.tally

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.account.DELETION_GOES_ON_TAG
import dk.bjarkebjarke.tally.start.StartUiState
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// trace: M3-13.3.1.1 AUTH-04.5

/**
 * M3-13.3.1.1 (F12): what a start shows while it goes on with an account deletion, on the device with ATF checks on
 * (P15). The root is given the state: on the emulators a deletion ends too fast to be seen.
 */
@RunWith(AndroidJUnit4::class)
class DeletionGoesOnScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun enableChecks() {
        compose.enableAccessibilityChecks()
    }

    @Test
    fun aStartThatGoesOnWithADeletionSaysSo() {
        compose.setContent { TallyAppNoOps(StartUiState.Deleting) }
        compose.onNodeWithTag(DELETION_GOES_ON_TAG).assertExists()
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.onNodeWithText(context.getString(R.string.delete_account_running)).assertIsDisplayed()
        reportingAccessibilityFailures { compose.onAllNodes(isRoot()).tryPerformAccessibilityChecks() }
    }
}
