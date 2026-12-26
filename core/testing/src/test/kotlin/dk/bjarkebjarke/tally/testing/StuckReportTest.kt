package dk.bjarkebjarke.tally.testing

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

// trace: M2-360

/**
 * #1651: a flow test's end timed out and said only that 30 s had passed, so which wait it was and what Firestore was
 * doing had to be dug out of the next test's crash. The negative cases: idle threads and other connections are left
 * out, and a step that ends in time or fails by itself is left alone.
 */
class StuckReportTest {
    private val netstat =
        """
        Active Internet connections (w/o servers)
        Proto Recv-Q Send-Q Local Address           Foreign Address         State
        tcp        0      0 ::ffff:10.0.2.16:40000  ::ffff:10.0.2.2:9099    ESTABLISHED
        tcp6       0      1 ::ffff:10.0.2.16:40002  ::ffff:10.0.2.2:8080    SYN_SENT
        """.trimIndent()

    private fun frame(
        type: String,
        method: String,
        line: Int = 1,
    ) = StackTraceElement(type, method, "F.java", line)

    private val idle =
        "FirestoreWorker" to
            arrayOf(
                frame("jdk.internal.misc.Unsafe", "park"),
                frame("java.util.concurrent.ThreadPoolExecutor", "getTask"),
                frame("com.google.firebase.firestore.util.AsyncQueue", "run"),
            )
    private val connecting =
        "grpc-okhttp-4" to
            arrayOf(
                frame("libcore.io.Linux", "connect"),
                frame("java.net.Socket", "connect"),
                frame("io.grpc.okhttp.OkHttpClientTransport\$3", "run", 726),
            )
    private val shuttingDown =
        "FirestoreWorker" to
            arrayOf(
                frame("jdk.internal.misc.Unsafe", "park"),
                frame("java.util.concurrent.CountDownLatch", "await"),
                frame("io.grpc.internal.ManagedChannelImpl", "awaitTermination", 813),
                frame("io.grpc.internal.ForwardingManagedChannel", "awaitTermination", 57),
                frame("io.grpc.android.AndroidChannelBuilder\$AndroidChannel", "awaitTermination", 272),
                frame("com.google.firebase.firestore.remote.GrpcCallProvider", "shutdown", 186),
            )
    private val reading =
        "grpc-okhttp-0" to
            arrayOf(
                frame("libcore.io.Linux", "recvfrom"),
                frame("io.grpc.okhttp.OkHttpClientTransport\$4", "run", 784),
            )
    private val unrelated = "main" to arrayOf(frame("android.os.MessageQueue", "nativePollOnce"))

    @Test
    fun namesTheConnectionThatIsNotAnsweredAndNoOther() {
        val report = stuckReport(netstat, emptyList())

        report.lines().first() shouldBe "connecting: ::ffff:10.0.2.2:8080"
        report shouldNotContain "9099"
    }

    @Test
    fun saysThatNothingIsConnecting() {
        stuckReport(netstat.lines().dropLast(1).joinToString("\n"), emptyList()) shouldBe
            "connecting: no TCP connection in SYN_SENT"
    }

    @Test
    fun aNetstatThatDidNotRunIsNotReadAsNothingConnecting() {
        stuckReport("netstat: Permission denied", emptyList()) shouldBe
            "connecting: netstat not read: netstat: Permission denied"
    }

    @Test
    fun namesTheBusyThreadsTheShutdownFirstAndTheConnectNext() {
        val report = stuckReport(netstat, listOf(idle, reading, connecting, unrelated, shuttingDown))

        report.lines().drop(1) shouldBe
            listOf(
                "FirestoreWorker: Unsafe.park:1 < ManagedChannelImpl.awaitTermination:813 < " +
                    "GrpcCallProvider.shutdown:186",
                "grpc-okhttp-4: Linux.connect:1 < OkHttpClientTransport\$3.run:726",
                "grpc-okhttp-0: Linux.recvfrom:1 < OkHttpClientTransport\$4.run:784",
            )
    }

    @Test
    fun aDeepStackKeepsThreeSdkFramesAndTheShutdownBelowThem() {
        val deep =
            "FirestoreWorker" to
                arrayOf(
                    frame("jdk.internal.misc.Unsafe", "park"),
                    frame("io.grpc.internal.ManagedChannelImpl", "awaitTermination", 813),
                    frame("com.google.firebase.firestore.remote.FirestoreChannel", "close"),
                    frame("com.google.firebase.firestore.remote.Datastore", "stop"),
                    frame("com.google.firebase.firestore.remote.RemoteStore", "end"),
                    frame("com.google.firebase.firestore.remote.GrpcCallProvider", "shutdown", 186),
                )

        stuckReport(netstat, listOf(deep)).lines().last() shouldBe
            "FirestoreWorker: Unsafe.park:1 < ManagedChannelImpl.awaitTermination:813 < FirestoreChannel.close:1 < " +
            "Datastore.stop:1 < GrpcCallProvider.shutdown:186"
    }

    // executeShellCommand hands on the output only: a command that fails leaves it empty.
    @Test
    fun anEmptyOutputSaysThatItIsEmpty() {
        stuckReport("", emptyList()) shouldBe "connecting: netstat not read: no output"
    }

    @Test
    fun aStepThatDoesNotEndNamesItselfAndTheReport() {
        val failure =
            shouldThrow<AssertionError> {
                runBlocking { endStep("the clear", SHORT_MS, { "what was seen" }) { awaitCancellation() } }
            }

        failure.message shouldBe "the end of the session: the clear did not end in $SHORT_MS ms\nwhat was seen"
    }

    @Test
    fun aReportThatFailsDoesNotReplaceTheTimeout() {
        val failure =
            shouldThrow<AssertionError> {
                runBlocking { endStep("the clear", SHORT_MS, { error("no shell") }) { awaitCancellation() } }
            }

        failure.message.orEmpty() shouldContain "did not end in $SHORT_MS ms\nno report: "
        failure.message.orEmpty() shouldContain "no shell"
    }

    @Test
    fun aStepThatEndsAnswersAndNoReportIsMade() {
        var reports = 0

        val answer = runBlocking { endStep("the clear", LONG_MS, { "${reports++}" }) { null } }

        answer shouldBe null
        reports shouldBe 0
    }

    @Test
    fun aStepsOwnFailureIsTheOneThrown() {
        shouldThrow<IllegalStateException> {
            runBlocking { endStep("the clear", LONG_MS, { "" }) { error("the step's own") } }
        }.message shouldBe "the step's own"
    }

    private companion object {
        const val SHORT_MS = 20L
        const val LONG_MS = 5_000L
    }
}
