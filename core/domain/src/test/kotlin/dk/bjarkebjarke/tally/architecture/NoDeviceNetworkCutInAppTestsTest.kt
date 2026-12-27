package dk.bjarkebjarke.tally.architecture

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.File

// trace: M2-360.1

/**
 * #1651: a flow test of :app that turns the emulator's Wi-Fi and mobile data off and on can leave a later connect
 * unanswered, and the end of a later test then times out. Such a test fakes `Connectivity` and calls Firestore's
 * `disableNetwork()` instead. :processdeath drives the installed app from outside and cannot, so it is not read here.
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
    fun noFlowTestOfTheAppCutsTheDevicesNetwork() {
        // The app's own emulator tests, the helpers they share and core:data's.
        listOf("app/src/androidTest", "core/testing-android/src", "core/data/src/androidTest").forEach { path ->
            val files = File("../../$path").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
            files.size shouldBeGreaterThan 0
            files.flatMap { file -> cuts(file.readText()).map { "${file.name}: $it" } }.shouldBeEmpty()
        }
    }
}
