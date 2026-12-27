package dk.bjarkebjarke.tally.account

import android.database.sqlite.SQLiteFullException
import android.os.OperationCanceledException
import dk.bjarkebjarke.tally.AppDispatchers
import dk.bjarkebjarke.tally.domain.export.DataExport
import dk.bjarkebjarke.tally.domain.export.ExportFormat
import dk.bjarkebjarke.tally.domain.export.ExportRead
import dk.bjarkebjarke.tally.domain.export.ExportedList
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeExportSource
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.Instant

// trace: M2-28

/** M2-28 (L17): the choice, the server read before the picker, and what a cancelled or failed picker leaves. */
@OptIn(ExperimentalCoroutinesApi::class)
class ExportViewModelTest {
    private val at = Instant.parse("2026-12-12T08:00:00Z")
    private val list = TallyList("l1", ListKind.PLAIN, "Films", "u1", null, at, at, 1, 0)
    private val item = ListItem("i1", "Alien", false, null, null, "u1", at, at, "u1")
    private val connectivity = FakeConnectivity()
    private val source = FakeExportSource(ExportRead.Lists(listOf(ExportedList(list, listOf(item)))))
    private val session = FakeSessionState(signedIn = true)

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel(io: CoroutineDispatcher = UnconfinedTestDispatcher()) =
        ExportViewModel(
            DataExport(connectivity, source) { at },
            AppDispatchers(io, UnconfinedTestDispatcher()),
            session,
        )

    private fun signOutAndIn() {
        session.signedIn = false
        session.signedIn = true
    }

    @Test
    fun theRowOpensTheChoiceAndCancelClosesItWithoutReading() {
        val viewModel = viewModel()
        viewModel.start()
        viewModel.uiState.value.choosing shouldBe true
        viewModel.cancel()
        viewModel.uiState.value shouldBe ExportUiState()
        source.reads shouldBe 0
    }

    @Test
    fun choosingReadsOnceAndAsksThePickerForTheFile() {
        val viewModel = viewModel()
        viewModel.start()
        viewModel.choose(ExportFormat.Csv)
        val state = viewModel.uiState.value
        state.choosing shouldBe false
        state.working shouldBe false
        state.ready?.name shouldBe "tally-export.csv"
        source.reads shouldBe 1
    }

    @Test
    fun offlineItSaysSoAndOpensNoPicker() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.start()
        viewModel.choose(ExportFormat.Json)
        viewModel.uiState.value shouldBe ExportUiState(message = ExportMessage.NeedsConnection)
        source.reads shouldBe 0
    }

    @Test
    fun aFailedReadSaysSoAndOpensNoPicker() {
        source.answer = ExportRead.Failed
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Json)
        viewModel.uiState.value shouldBe ExportUiState(message = ExportMessage.Failed)
    }

    @Test
    fun aCancelledPickerWritesNothingAndShowsNoMessage() {
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Json)
        viewModel.pickerOpened()
        viewModel.picked(null)
        viewModel.uiState.value shouldBe ExportUiState()
    }

    @Test
    fun aChosenFileGetsTheContentAndSaidSaved() {
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Json)
        val content =
            viewModel.uiState.value.ready!!
                .content
        val out = ByteArrayOutputStream()
        viewModel.pickerOpened()
        viewModel.picked { out }
        out.toString(Charsets.UTF_8) shouldBe content
        viewModel.uiState.value shouldBe ExportUiState(message = ExportMessage.Saved)
    }

    @Test
    fun aStreamThatCannotOpenOrWriteSaysSaveFailed() {
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Csv)
        viewModel.pickerOpened()
        viewModel.picked { null }
        viewModel.uiState.value shouldBe ExportUiState(message = ExportMessage.SaveFailed)
        viewModel.choose(ExportFormat.Csv)
        viewModel.pickerOpened()
        viewModel.picked {
            object : OutputStream() {
                override fun write(b: Int) = throw IOException("full")
            }
        }
        viewModel.uiState.value shouldBe ExportUiState(message = ExportMessage.SaveFailed)
    }

    // trace: M2-339

    /** M2-339 opening the file can be refused with more than an IOException; that must not close the app. */
    @Test
    fun aRefusalToOpenTheFileSaysSaveFailed() {
        val refusals =
            listOf(
                SecurityException("no permission"),
                IllegalArgumentException("unknown document"),
                IllegalStateException("provider gone"),
                UnsupportedOperationException("cannot write"),
                SQLiteFullException("the provider's database is full"),
                OperationCanceledException("the provider gave up"),
            )
        for (refusal in refusals) {
            val viewModel = viewModel()
            viewModel.choose(ExportFormat.Json)
            viewModel.pickerOpened()
            viewModel.picked { throw refusal }
            viewModel.uiState.value shouldBe ExportUiState(message = ExportMessage.SaveFailed)
        }
    }

    /** M2-339: a cancellation is an IllegalStateException to the JVM, but not a refusal: nothing is said. */
    @Test
    fun aCancellationWhileWritingIsNotASaveFailure() {
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Json)
        viewModel.pickerOpened()
        viewModel.picked { throw CancellationException("cancelled") }
        viewModel.uiState.value shouldBe ExportUiState()
    }

    // trace: M2-28

    /** R1-01: once the picker is opened the file is no longer "ready", so a new composition cannot open it again. */
    @Test
    fun openingThePickerTakesTheFileOutOfReadyButTheAnswerStillWritesIt() {
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Json)
        val content =
            viewModel.uiState.value.ready!!
                .content
        viewModel.pickerOpened()
        viewModel.uiState.value.ready shouldBe null
        val out = ByteArrayOutputStream()
        viewModel.picked { out }
        out.toString(Charsets.UTF_8) shouldBe content
    }

    @Test
    fun anAnswerWithNoOpenedPickerWritesNothing() {
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Json)
        val out = ByteArrayOutputStream()
        viewModel.picked { out }
        out.size() shouldBe 0
    }

    /** R1-02: no app can create the document: the file is dropped and the save is said to have failed. */
    @Test
    fun aPickerThatCannotOpenSaysSaveFailedAndDropsTheFile() {
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Csv)
        viewModel.pickerOpened()
        viewModel.pickerFailed()
        viewModel.uiState.value shouldBe ExportUiState(message = ExportMessage.SaveFailed)
        val out = ByteArrayOutputStream()
        viewModel.picked { out }
        out.size() shouldBe 0
    }

    /** R1-03: the picker made an empty document for a file the view model no longer holds: say it was not saved. */
    @Test
    fun anAnswerWithNoReadyFileSaysSaveFailedAndWritesNothing() {
        val viewModel = viewModel()
        val out = ByteArrayOutputStream()
        viewModel.picked { out }
        out.size() shouldBe 0
        viewModel.uiState.value shouldBe ExportUiState(message = ExportMessage.SaveFailed)
    }

    /** R1-04: a double tap on a format, or the row, while the read runs changes nothing and reads once. */
    @Test
    fun whileTheReadRunsASecondChoiceAndTheRowChangeNothing() {
        val gate = CompletableDeferred<Unit>()
        source.gate = gate
        val viewModel = viewModel()
        viewModel.start()
        viewModel.choose(ExportFormat.Json)
        viewModel.uiState.value shouldBe ExportUiState(working = true)
        viewModel.choose(ExportFormat.Csv)
        viewModel.start()
        viewModel.uiState.value shouldBe ExportUiState(working = true)
        gate.complete(Unit)
        source.reads shouldBe 1
        viewModel.uiState.value.ready
            ?.name shouldBe "tally-export.json"
    }

    // trace: M2-115

    /** M2-115: sorting and serializing thousands of items must not hold up the main thread. */
    @Test
    fun theFileIsPreparedOffTheMainThread() {
        val background = StandardTestDispatcher()
        val viewModel =
            ExportViewModel(
                DataExport(connectivity, source) { at },
                AppDispatchers(UnconfinedTestDispatcher(), background),
                session,
            )
        viewModel.choose(ExportFormat.Json)
        source.reads shouldBe 0
        viewModel.uiState.value shouldBe ExportUiState(working = true)
        background.scheduler.advanceUntilIdle()
        source.reads shouldBe 1
        viewModel.uiState.value.ready
            ?.name shouldBe "tally-export.json"
    }

    @Test
    fun aMessageIsShownOnce() {
        source.answer = ExportRead.Failed
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Csv)
        viewModel.messageShown()
        viewModel.uiState.value shouldBe ExportUiState()
    }

    // trace: M2-180.3

    /** M2-180.3: the read is cancelled, so its file reaches nobody, also once it would have answered. */
    @Test
    fun aSignOutDuringTheReadEmptiesTheStateAndDropsTheFile() {
        val gate = CompletableDeferred<Unit>()
        source.gate = gate
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Json)
        session.signedIn = false
        viewModel.uiState.value shouldBe ExportUiState()
        session.signedIn = true
        gate.complete(Unit)
        viewModel.uiState.value shouldBe ExportUiState()
    }

    @Test
    fun aReadThatFailsAfterASignOutSaysNothing() {
        val gate = CompletableDeferred<Unit>()
        source.gate = gate
        source.answer = ExportRead.Failed
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Json)
        signOutAndIn()
        gate.complete(Unit)
        viewModel.uiState.value shouldBe ExportUiState()
    }

    @Test
    fun aSignOutClosesTheChoiceAndDropsAWaitingFileAndMessage() {
        val viewModel = viewModel()
        viewModel.start()
        signOutAndIn()
        viewModel.uiState.value shouldBe ExportUiState()
        viewModel.choose(ExportFormat.Json)
        signOutAndIn()
        viewModel.uiState.value shouldBe ExportUiState()
        source.answer = ExportRead.Failed
        viewModel.choose(ExportFormat.Json)
        signOutAndIn()
        viewModel.uiState.value shouldBe ExportUiState()
    }

    /** The picker can answer to the next account: nothing is written and nothing is said, cancelled or not. */
    @Test
    fun aPickerAnswerAfterASignOutWritesNothingAndSaysNothing() {
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Json)
        viewModel.pickerOpened()
        signOutAndIn()
        val out = ByteArrayOutputStream()
        viewModel.picked { out }
        viewModel.picked(null)
        out.size() shouldBe 0
        viewModel.uiState.value shouldBe ExportUiState()
    }

    /** The write the user asked for ends, but its message is not for the next account. */
    @Test
    fun aWriteThatEndsAfterASignOutSaysNothing() {
        val io = StandardTestDispatcher()
        val viewModel = viewModel(io)
        viewModel.choose(ExportFormat.Json)
        val content =
            viewModel.uiState.value.ready!!
                .content
        viewModel.pickerOpened()
        val out = ByteArrayOutputStream()
        viewModel.picked { out }
        signOutAndIn()
        io.scheduler.advanceUntilIdle()
        out.toString(Charsets.UTF_8) shouldBe content
        viewModel.uiState.value shouldBe ExportUiState()
    }

    @Test
    fun theNextAccountsExportRunsAsUsual() {
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Json)
        viewModel.pickerOpened()
        signOutAndIn()
        viewModel.choose(ExportFormat.Csv)
        viewModel.uiState.value.ready
            ?.name shouldBe "tally-export.csv"
        viewModel.pickerOpened()
        viewModel.picked { ByteArrayOutputStream() }
        viewModel.uiState.value shouldBe ExportUiState(message = ExportMessage.Saved)
    }

    // trace: M2-340

    /** M2-340: the cancel stops the read; its late answer asks for no picker and nothing is said. */
    @Test
    fun cancellingTheReadSaysNothingAndALateAnswerAsksForNoPicker() {
        for (answer in listOf(source.answer, ExportRead.Failed)) {
            val gate = CompletableDeferred<Unit>()
            source.gate = gate
            source.answer = answer
            val viewModel = viewModel()
            viewModel.choose(ExportFormat.Json)
            viewModel.cancel()
            viewModel.uiState.value shouldBe ExportUiState()
            gate.complete(Unit)
            viewModel.uiState.value shouldBe ExportUiState()
        }
    }

    /** M2-340: the read can end while the Cancel is on its way; then nothing is said and no picker opens. */
    @Test
    fun aCancelThatMeetsAFinishedReadStillOpensNoPicker() {
        for (answer in listOf(source.answer, ExportRead.Failed)) {
            source.answer = answer
            val viewModel = viewModel()
            viewModel.choose(ExportFormat.Json)
            viewModel.cancel()
            viewModel.uiState.value shouldBe ExportUiState()
        }
    }

    @Test
    fun aCancelThatMeetsTheOfflineAnswerSaysNothing() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Json)
        viewModel.cancel()
        viewModel.uiState.value shouldBe ExportUiState()
    }

    /** M2-340: the next export reads anew, and only its own answer counts. */
    @Test
    fun afterACancelTheNextExportReadsAgain() {
        val first = CompletableDeferred<Unit>()
        source.gate = first
        val viewModel = viewModel()
        viewModel.choose(ExportFormat.Json)
        viewModel.cancel()
        source.gate = null
        viewModel.start()
        viewModel.choose(ExportFormat.Csv)
        first.complete(Unit)
        source.reads shouldBe 2
        viewModel.uiState.value.ready
            ?.name shouldBe "tally-export.csv"
    }
}

/** M2-28: an [ExportViewModel] over an empty server answer, for the Account route's and host's tests. */
@OptIn(ExperimentalCoroutinesApi::class)
fun idleExportViewModel(
    connectivity: FakeConnectivity = FakeConnectivity(),
    source: FakeExportSource = FakeExportSource(),
    session: FakeSessionState = FakeSessionState(signedIn = true),
): ExportViewModel =
    ExportViewModel(
        DataExport(connectivity, source) { Instant.EPOCH },
        AppDispatchers(UnconfinedTestDispatcher(), UnconfinedTestDispatcher()),
        session,
    )
