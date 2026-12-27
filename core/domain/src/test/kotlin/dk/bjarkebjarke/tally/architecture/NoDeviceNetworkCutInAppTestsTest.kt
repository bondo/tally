package dk.bjarkebjarke.tally.architecture

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.File

// trace: M2-360.1
// trace: M2-360.3

/**
 * #1651: an instrumented test that turns the emulator's Wi-Fi and mobile data off and on can leave a later connect
 * unanswered, and a later test on that emulator then times out. A flow test of :app fakes `Connectivity` and calls
 * Firestore's `disableNetwork()` instead. :processdeath, outside the app's process, asks the benchmark build to
 * call it (M2-360.3).
 */
class NoDeviceNetworkCutInAppTestsTest {
    private val cut = Regex("""\bsvc\s+(wifi|data|\$)|\bcmd\s+(wifi|connectivity|phone)\b|airplane_mode""")

    private fun cuts(source: String): List<String> = source.lines().filter(cut::containsMatchIn).map(String::trim)

    @Test
    fun everyWayOfCuttingTheNetworkByShellIsFound() {
        listOf(
            """shell("svc wifi disable")""",
            """listOf("svc wifi ${'$'}state", "svc data ${'$'}state")""",
            """executeShellCommand("svc ${'$'}it ${'$'}word")""",
            """shell("cmd connectivity airplane-mode enable")""",
            """shell("cmd wifi set-wifi-enabled disabled")""",
            """shell("settings put global airplane_mode_on 1")""",
        ).forEach { cuts(it).size shouldBe 1 }
    }

    @Test
    fun aFakedOrFirestoreOnlyCutIsNotFound() {
        listOf(
            "network.online = false",
            "Tasks.await(firestore.disableNetwork())",
            """executeShellCommand("netstat -atnW")""",
            """shell("svc power stayon true")""",
        ).flatMap(::cuts).shouldBeEmpty()
    }

    @Test
    fun noInstrumentedTestCutsTheDevicesNetwork() {
        // The app's own emulator tests, the helpers they share, core:data's and the process-death tests.
        listOf(
            "app/src/androidTest",
            "core/testing-android/src",
            "core/data/src/androidTest",
            "processdeath/src",
        ).forEach { path ->
            val files = File("../../$path").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
            files.size shouldBeGreaterThan 0
            files.flatMap { file -> cuts(file.readText()).map { "${file.name}: $it" } }.shouldBeEmpty()
        }
    }
}
