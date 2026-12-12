package dk.bjarkebjarke.tally.household

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// trace: M1-21 HH-06.7 HH-06.8

/** M1-21 (HH-06, P8): the removal and household-deleted notices are dialogs the user must acknowledge. */
@RunWith(RobolectricTestRunner::class)
class HouseholdNoticeDialogTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private var acknowledged = 0

    private fun show(notice: HouseholdNotice) = compose.setContent { HouseholdNoticeDialog(notice) { acknowledged++ } }

    private fun text(
        id: Int,
        vararg args: Any,
    ) = context.getString(id, *args)

    @Test
    fun theDeletedNoticeNamesTheHousehold() {
        show(HouseholdNotice.HouseholdDeleted("Home"))
        compose.onNodeWithText(text(R.string.gate_notice_deleted)).assertExists()
        compose.onNodeWithText(text(R.string.notice_deleted_body_named, "Home")).assertExists()
    }

    @Test
    fun theDeletedNoticeWithNoCopyHasTheBodyWithoutAName() {
        show(HouseholdNotice.HouseholdDeleted(null))
        compose.onNodeWithText(text(R.string.notice_deleted_body)).assertExists()
        compose.onNodeWithText(text(R.string.notice_deleted_body_named, "null")).assertDoesNotExist()
    }

    @Test
    fun theRemovedNoticeNamesTheHousehold() {
        show(HouseholdNotice.Removed("Home"))
        compose.onNodeWithText(text(R.string.gate_notice_removed)).assertExists()
        compose.onNodeWithText(text(R.string.notice_removed_body_named, "Home")).assertExists()
    }

    @Test
    fun theRemovedNoticeWithNoCopyHasTheBodyWithoutAName() {
        show(HouseholdNotice.Removed(null))
        compose.onNodeWithText(text(R.string.notice_removed_body)).assertExists()
    }

    @Test
    fun onlyTheButtonAcknowledges() {
        show(HouseholdNotice.Removed("Home"))
        compose.onNodeWithText(text(R.string.notice_removed_body_named, "Home")).performClick()
        acknowledged shouldBe 0
        compose.onNodeWithText(text(R.string.gate_notice_ok)).assertHasClickAction().performClick()
        acknowledged shouldBe 1
    }

    /** R1-01: Back (like a tap outside) must not acknowledge the notice; only the button does. */
    @Test
    fun backDoesNotAcknowledgeAndTheButtonStays() {
        show(HouseholdNotice.Removed("Home"))
        Espresso.pressBackUnconditionally()
        compose.waitForIdle()
        acknowledged shouldBe 0
        compose.onNodeWithText(text(R.string.gate_notice_ok)).assertExists()
    }
}
