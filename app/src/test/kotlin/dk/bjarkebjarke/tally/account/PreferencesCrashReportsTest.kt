package dk.bjarkebjarke.tally.account

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.domain.account.CrashReportsLocalUserData
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.coroutines.CoroutineContext

// trace: M2-132
// trace: M2-221

/** M1-122 (privacy Q3): "Send crash reports" is off until the user turns it on, and the choice survives a restart. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PreferencesCrashReportsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val collection = mutableListOf<Boolean>()
    private var deletedUnsent = 0

    /** Runs what is dispatched to it at once. */
    private val now = UnconfinedTestDispatcher()

    private fun crashReports() =
        PreferencesCrashReports(context, {
            collection += it
        }, { deletedUnsent++ }, now)

    @Test
    fun offUntilTheUserTurnsItOn(): Unit =
        runBlocking {
            crashReports().isSending() shouldBe false
            collection shouldBe emptyList()
        }

    @Test
    fun turningItOnTellsCrashlyticsAndSurvivesANewInstance(): Unit =
        runBlocking {
            crashReports().setSending(true)
            collection shouldBe listOf(true)
            crashReports().isSending() shouldBe true
        }

    @Test
    fun turningItOffAgainTellsCrashlyticsAndSurvivesANewInstance(): Unit =
        runBlocking {
            val crashReports = crashReports()
            crashReports.setSending(true)
            crashReports.setSending(false)
            collection shouldBe listOf(true, false)
            crashReports().isSending() shouldBe false
        }

    @Test
    fun startingTheAppAppliesTheStoredChoice(): Unit =
        runBlocking {
            crashReports().setSending(true)
            collection.clear()
            crashReports().applyStored()
            collection shouldBe listOf(true)
        }

    @Test
    fun startingTheAppWithNoChoiceStoredKeepsCollectionOff(): Unit =
        runBlocking {
            crashReports().applyStored()
            collection shouldBe listOf(false)
        }

    @Test
    fun theChoiceIsNotKeptInTheHouseholdFilesThatSignOutClears(): Unit =
        runBlocking {
            crashReports().setSending(true)
            context.getSharedPreferences("household_name", Context.MODE_PRIVATE).all shouldBe emptyMap()
        }

    @Test
    fun startingTheAppWithNoChoiceStoredDeletesReportsRecordedWhileItWasOff(): Unit =
        runBlocking {
            crashReports().applyStored()
            deletedUnsent shouldBe 1
        }

    @Test
    fun startingTheAppWithTheChoiceOffDeletesUnsentReports(): Unit =
        runBlocking {
            val crashReports = crashReports()
            crashReports.setSending(true)
            crashReports.setSending(false)
            deletedUnsent = 0
            crashReports().applyStored()
            deletedUnsent shouldBe 1
        }

    @Test
    fun startingTheAppWithTheChoiceOnKeepsUnsentReports(): Unit =
        runBlocking {
            crashReports().setSending(true)
            crashReports().applyStored()
            deletedUnsent shouldBe 0
        }

    @Test
    fun turningItOffDeletesUnsentReportsAndTurningItOnDoesNot(): Unit =
        runBlocking {
            val crashReports = crashReports()
            crashReports.setSending(true)
            deletedUnsent shouldBe 0
            crashReports.setSending(false)
            deletedUnsent shouldBe 1
        }

    @Test
    fun theUnsentReportsAreDeletedBeforeCollectionIsSwitchedOnOrOff(): Unit =
        runBlocking {
            val order = mutableListOf<String>()
            val crashReports =
                PreferencesCrashReports(
                    context,
                    { order += "collection:$it" },
                    { order += "delete" },
                    now,
                )
            crashReports.setSending(false)
            order shouldBe listOf("collection:false", "delete")
        }

    /** M2-132: the stored choice is still on when a process ended before its clear; the next start's clear stops it. */
    @Test
    fun aSignedOutStartStopsWhatTheStartUpTookFromTheStoredChoice(): Unit =
        runBlocking {
            crashReports().setSending(true)
            collection.clear()
            val started = crashReports()

            started.applyStored()
            CrashReportsLocalUserData(FakeLocalUserData(), started).clear()

            collection shouldBe listOf(true, false)
            crashReports().isSending() shouldBe false
        }

    /** M2-132: a choice the store did not take is not reported as saved, so the clear fails and runs again. */
    @Test
    fun aChoiceThatCannotBeSavedAnswersFalseAndStillStopsCollection(): Unit =
        runBlocking {
            crashReports().setSending(true)
            collection.clear()
            val failing =
                PreferencesCrashReports(
                    FailingCommits(context),
                    { collection += it },
                    { deletedUnsent++ },
                    now,
                )

            failing.setSending(false) shouldBe false

            collection shouldBe listOf(false)
            crashReports().setSending(false) shouldBe true
        }

    /** M2-132: the session's clear stops Crashlytics' collection too, not only the stored setting. */
    @Test
    fun theSessionsClearStopsCollectionAndTheNextStartKeepsItStopped(): Unit =
        runBlocking {
            crashReports().setSending(true)
            collection.clear()

            CrashReportsLocalUserData(FakeLocalUserData(), crashReports()).clear()

            collection shouldBe listOf(false)
            deletedUnsent shouldBe 1
            crashReports().applyStored()
            collection shouldBe listOf(false, false)
            crashReports().isSending() shouldBe false
        }

    private val io = QueuedDispatcher()

    private fun queued() = PreferencesCrashReports(context, { collection += it }, { deletedUnsent++ }, io)

    private fun caller() = CoroutineScope(now)

    private fun stored() =
        context.getSharedPreferences("crash_reports", Context.MODE_PRIVATE).getBoolean("sending", false)

    /** M2-221: the write, Crashlytics' switch and the delete of unsent reports all wait for [io]. */
    @Test
    fun theChoiceIsStoredAndAppliedOnTheIoDispatcher() {
        val write = caller().launch { queued().setSending(false) }

        write.isCompleted shouldBe false
        collection shouldBe emptyList()
        deletedUnsent shouldBe 0

        io.runNewestFirst()

        write.isCompleted shouldBe true
        collection shouldBe listOf(false)
        deletedUnsent shouldBe 1
    }

    /** M2-221: the IO dispatcher's order is not the order of the taps. */
    @Test
    fun ofTwoQuickChoicesTheLastIsStoredAndApplied() {
        listOf(true, false).forEach { last ->
            collection.clear()
            val crashReports = queued()
            caller().launch { crashReports.setSending(!last) }
            caller().launch { crashReports.setSending(last) }

            io.runNewestFirst()

            stored() shouldBe last
            collection shouldBe listOf(!last, last)
        }
    }

    @Test
    fun aChoiceIsAnsweredWhileItIsStillBeingSaved() {
        val crashReports = queued()
        caller().launch { crashReports.setSending(true) }
        caller().launch { crashReports.setSending(false) }
        caller().launch { crashReports.setSending(true) }

        var answer: Boolean? = null
        caller().launch { answer = crashReports.isSending() }

        answer shouldBe true
    }

    @Test
    fun aChoiceIsStoredAlsoWhenTheCallerIsGoneBeforeItIsSaved() {
        val scope = caller()
        val crashReports = queued()
        scope.launch { crashReports.setSending(false) }
        scope.launch { crashReports.setSending(true) }
        scope.cancel()

        io.runNewestFirst()

        stored() shouldBe true
    }

    @Test
    fun theFirstReadOfTheStoredChoiceRunsOnTheIoDispatcher() {
        runBlocking { crashReports().setSending(true) }
        val crashReports = queued()
        var answer: Boolean? = null
        caller().launch { answer = crashReports.isSending() }

        answer shouldBe null
        io.runNewestFirst()
        answer shouldBe true
    }

    /** M2-221: the screen opens with the switch as it is, not off first. */
    @Test
    fun afterTheStartUpTheStoredChoiceIsAnsweredAtOnce() {
        runBlocking { crashReports().setSending(true) }
        val crashReports = queued()
        crashReports.applyStored()

        var answer: Boolean? = null
        caller().launch { answer = crashReports.isSending() }

        answer shouldBe true
    }

    @Test
    fun aChoiceMadeWhileTheFirstReadRunsWinsOverIt() {
        val crashReports = queued()
        var answer: Boolean? = null
        caller().launch { answer = crashReports.isSending() }
        caller().launch { crashReports.setSending(true) }

        io.runOldestFirst()

        answer shouldBe true
    }
}

/** Holds what is dispatched until the test runs it. */
private class QueuedDispatcher : CoroutineDispatcher() {
    private val queue = ArrayDeque<Runnable>()

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        queue += block
    }

    fun runNewestFirst() {
        while (queue.isNotEmpty()) queue.removeLast().run()
    }

    fun runOldestFirst() {
        while (queue.isNotEmpty()) queue.removeFirst().run()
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
