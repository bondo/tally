package dk.bjarkebjarke.tally.data.list

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

// trace: M2-129

/** M2-129: a listener is torn down off the thread its callbacks run on, so a late callback must not report. */
class ListenerGateTest {
    private val gate = ListenerGate()
    private val done = mutableListOf<String>()

    @Test
    fun aReportRunsWhileTheListenerIsOpen() {
        gate.report { done += "report" }
        gate.close { done += "detach" }
        done shouldBe listOf("report", "detach")
    }

    @Test
    fun aReportAfterTheCloseDoesNotRun() {
        gate.close { done += "detach" }
        gate.report { done += "report" }
        done shouldBe listOf("detach")
    }

    @Test
    fun aCloseWaitsForTheReportThatIsRunning() {
        val reporting = CountDownLatch(1)
        val release = CountDownLatch(1)
        val detached = CountDownLatch(1)
        val report =
            thread {
                gate.report {
                    reporting.countDown()
                    release.await()
                    done += "report"
                }
            }
        reporting.await()
        val close =
            thread {
                gate.close {
                    done += "detach"
                    detached.countDown()
                }
            }
        detached.await(WAIT_MS, TimeUnit.MILLISECONDS) shouldBe false
        release.countDown()
        report.join()
        close.join()
        done shouldBe listOf("report", "detach")
    }

    private companion object {
        const val WAIT_MS = 200L
    }
}
