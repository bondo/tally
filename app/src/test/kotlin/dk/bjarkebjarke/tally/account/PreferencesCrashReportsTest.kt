package dk.bjarkebjarke.tally.account

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.domain.account.CrashReportsLocalUserData
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// trace: M2-132

/** M1-122 (privacy Q3): "Send crash reports" is off until the user turns it on, and the choice survives a restart. */
@RunWith(RobolectricTestRunner::class)
class PreferencesCrashReportsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val collection = mutableListOf<Boolean>()
    private var deletedUnsent = 0

    private fun crashReports() = PreferencesCrashReports(context, { collection += it }, { deletedUnsent++ })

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

    @Test
    fun startingTheAppWithNoChoiceStoredDeletesReportsRecordedWhileItWasOff() {
        crashReports().applyStored()
        deletedUnsent shouldBe 1
    }

    @Test
    fun startingTheAppWithTheChoiceOffDeletesUnsentReports() {
        val crashReports = crashReports()
        crashReports.setSending(true)
        crashReports.setSending(false)
        deletedUnsent = 0
        crashReports().applyStored()
        deletedUnsent shouldBe 1
    }

    @Test
    fun startingTheAppWithTheChoiceOnKeepsUnsentReports() {
        crashReports().setSending(true)
        crashReports().applyStored()
        deletedUnsent shouldBe 0
    }

    @Test
    fun turningItOffDeletesUnsentReportsAndTurningItOnDoesNot() {
        val crashReports = crashReports()
        crashReports.setSending(true)
        deletedUnsent shouldBe 0
        crashReports.setSending(false)
        deletedUnsent shouldBe 1
    }

    @Test
    fun theUnsentReportsAreDeletedBeforeCollectionIsSwitchedOnOrOff() {
        val order = mutableListOf<String>()
        val crashReports = PreferencesCrashReports(context, { order += "collection:$it" }, { order += "delete" })
        crashReports.setSending(false)
        order shouldBe listOf("collection:false", "delete")
    }

    /** M2-132: the session's clear stops Crashlytics' collection too, not only the stored setting. */
    @Test
    fun theSessionsClearStopsCollectionAndTheNextStartKeepsItStopped() {
        crashReports().setSending(true)
        collection.clear()

        runBlocking { CrashReportsLocalUserData(FakeLocalUserData(), crashReports()).clear() }

        collection shouldBe listOf(false)
        deletedUnsent shouldBe 1
        crashReports().applyStored()
        collection shouldBe listOf(false, false)
        crashReports().isSending() shouldBe false
    }
}
