package dk.bjarkebjarke.tally.account

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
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

    /** M2-132: the stored choice is still on when a process ended before its clear; the next start's clear stops it. */
    @Test
    fun aSignedOutStartStopsWhatTheStartUpTookFromTheStoredChoice() {
        crashReports().setSending(true)
        collection.clear()
        val started = crashReports()

        started.applyStored()
        runBlocking { CrashReportsLocalUserData(FakeLocalUserData(), started).clear() }

        collection shouldBe listOf(true, false)
        crashReports().isSending() shouldBe false
    }

    /** M2-132: a choice the store did not take is not reported as saved, so the clear fails and runs again. */
    @Test
    fun aChoiceThatCannotBeSavedAnswersFalseAndStillStopsCollection() {
        crashReports().setSending(true)
        collection.clear()
        val failing = PreferencesCrashReports(FailingCommits(context), { collection += it }, { deletedUnsent++ })

        failing.setSending(false) shouldBe false

        collection shouldBe listOf(false)
        crashReports().setSending(false) shouldBe true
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

/** A [Context] whose preference commits fail: nothing reaches the file, and commit answers false. */
private class FailingCommits(
    base: Context,
) : ContextWrapper(base) {
    override fun getSharedPreferences(
        name: String,
        mode: Int,
    ): SharedPreferences = Failing(super.getSharedPreferences(name, mode))

    private class Failing(
        private val prefs: SharedPreferences,
    ) : SharedPreferences by prefs {
        override fun edit(): SharedPreferences.Editor = FailingEditor(prefs.edit())
    }

    private class FailingEditor(
        private val editor: SharedPreferences.Editor,
    ) : SharedPreferences.Editor by editor {
        override fun putBoolean(
            key: String,
            value: Boolean,
        ): SharedPreferences.Editor = this

        override fun commit(): Boolean = false
    }
}
