package dk.bjarkebjarke.tally.account

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** M1-122 (privacy Q3): "Send crash reports" is off until the user turns it on, and the choice survives a restart. */
@RunWith(RobolectricTestRunner::class)
class PreferencesCrashReportsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val collection = mutableListOf<Boolean>()

    private fun crashReports() = PreferencesCrashReports(context) { collection += it }

    @Test
    fun offUntilTheUserTurnsItOn() {
        crashReports().isSending() shouldBe false
        collection shouldBe emptyList()
    }

    @Test
    fun turningItOnTellsCrashlyticsAndSurvivesANewInstance() {
        crashReports().setSending(true)
        collection shouldBe listOf(true)
        crashReports().isSending() shouldBe true
    }

    @Test
    fun turningItOffAgainTellsCrashlyticsAndSurvivesANewInstance() {
        val crashReports = crashReports()
        crashReports.setSending(true)
        crashReports.setSending(false)
        collection shouldBe listOf(true, false)
        crashReports().isSending() shouldBe false
    }

    @Test
    fun startingTheAppAppliesTheStoredChoice() {
        crashReports().setSending(true)
        collection.clear()
        crashReports().applyStored()
        collection shouldBe listOf(true)
    }

    @Test
    fun startingTheAppWithNoChoiceStoredKeepsCollectionOff() {
        crashReports().applyStored()
        collection shouldBe listOf(false)
    }

    @Test
    fun theChoiceIsNotKeptInTheHouseholdFilesThatSignOutClears() {
        crashReports().setSending(true)
        context.getSharedPreferences("household_name", Context.MODE_PRIVATE).all shouldBe emptyMap()
    }
}
