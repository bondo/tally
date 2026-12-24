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
import java.util.concurrent.CyclicBarrier
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext

// trace: M2-132
// trace: M2-221

private const val ROUNDS = 5_000

/** M1-122 (privacy Q3): "Send crash reports" is off until the user turns it on, and the choice survives a restart. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PreferencesCrashReportsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val collection = mutableListOf<Boolean>()
    private var deletedUnsent = 0

    /** Runs what is dispatched to it at once. */
    private val now = UnconfinedTestDispatcher()

    private fun PreferencesCrashReports.send(on: Boolean) = runBlocking { setSending(on) }

    private fun PreferencesCrashReports.sending() = runBlocking { isSending() }

    private fun crashReports() = PreferencesCrashReports(context, { collection += it }, { deletedUnsent++ }, now)

    @Test
    fun offUntilTheUserTurnsItOn() {
        crashReports().sending() shouldBe false
        collection shouldBe emptyList()
    }

    @Test
    fun turningItOnTellsCrashlyticsAndSurvivesANewInstance() {
        crashReports().send(true)
        collection shouldBe listOf(true)
        crashReports().sending() shouldBe true
    }

    @Test
    fun turningItOffAgainTellsCrashlyticsAndSurvivesANewInstance() {
        val crashReports = crashReports()
        crashReports.send(true)
        crashReports.send(false)
        collection shouldBe listOf(true, false)
        crashReports().sending() shouldBe false
    }

    @Test
    fun startingTheAppAppliesTheStoredChoice() {
        crashReports().send(true)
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
        crashReports().send(true)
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
        crashReports.send(true)
        crashReports.send(false)
        deletedUnsent = 0
        crashReports().applyStored()
        deletedUnsent shouldBe 1
    }

    @Test
    fun startingTheAppWithTheChoiceOnKeepsUnsentReports() {
        crashReports().send(true)
        crashReports().applyStored()
        deletedUnsent shouldBe 0
    }

    @Test
    fun turningItOffDeletesUnsentReportsAndTurningItOnDoesNot() {
        val crashReports = crashReports()
        crashReports.send(true)
        deletedUnsent shouldBe 0
        crashReports.send(false)
        deletedUnsent shouldBe 1
    }

    @Test
    fun theUnsentReportsAreDeletedBeforeCollectionIsSwitchedOnOrOff() {
        val order = mutableListOf<String>()
        val crashReports = PreferencesCrashReports(context, { order += "collection:$it" }, { order += "delete" }, now)
        crashReports.send(false)
        order shouldBe listOf("collection:false", "delete")
    }

    /** M2-132: the stored choice is still on when a process ended before its clear; the next start's clear stops it. */
    @Test
    fun aSignedOutStartStopsWhatTheStartUpTookFromTheStoredChoice() {
        crashReports().send(true)
        collection.clear()
        val started = crashReports()

        started.applyStored()
        runBlocking { CrashReportsLocalUserData(FakeLocalUserData(), started).clear() }

        collection shouldBe listOf(true, false)
        crashReports().sending() shouldBe false
    }

    /** M2-132: a choice the store did not take is not reported as saved, so the clear fails and runs again. */
    @Test
    fun aChoiceThatCannotBeSavedAnswersFalseAndStillStopsCollection() {
        crashReports().send(true)
        collection.clear()
        val failing = PreferencesCrashReports(FailingCommits(context), { collection += it }, { deletedUnsent++ }, now)

        failing.send(false) shouldBe false

        collection shouldBe listOf(false)
        crashReports().send(false) shouldBe true
    }

    /** M2-132: the session's clear stops Crashlytics' collection too, not only the stored setting. */
    @Test
    fun theSessionsClearStopsCollectionAndTheNextStartKeepsItStopped() {
        crashReports().send(true)
        collection.clear()

        runBlocking { CrashReportsLocalUserData(FakeLocalUserData(), crashReports()).clear() }

        collection shouldBe listOf(false)
        deletedUnsent shouldBe 1
        crashReports().applyStored()
        collection shouldBe listOf(false, false)
        crashReports().sending() shouldBe false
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

    /**
     * M2-221: a tap comes from the main thread and the session's clear from another. The window is between remembering
     * a choice and queueing its save, so it takes many rounds to hit.
     */
    @Test
    fun afterChoicesFromTwoThreadsTheAnswerIsWhatIsStored() {
        val crashReports = PreferencesCrashReports(context, {}, {}, now)
        val barrier = CyclicBarrier(2)
        var differed = 0

        repeat(ROUNDS) {
            val other =
                thread {
                    barrier.await()
                    crashReports.send(false)
                }
            barrier.await()
            crashReports.send(true)
            other.join()
            if (crashReports.sending() != stored()) differed++
        }

        differed shouldBe 0
    }

    @Test
    fun aSaveThatEndsDoesNotAnswerOverALaterChoiceStillWaiting() {
        val crashReports = queued()
        caller().launch { crashReports.setSending(true) }
        caller().launch { crashReports.setSending(false) }

        io.runOne()

        stored() shouldBe true
        crashReports.sending() shouldBe false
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
        crashReports().send(true)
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
        crashReports().send(true)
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

    fun runOne() = queue.removeFirst().run()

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
