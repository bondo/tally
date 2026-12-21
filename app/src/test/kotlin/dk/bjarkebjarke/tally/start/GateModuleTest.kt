package dk.bjarkebjarke.tally.start

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.testing.FakeMinVersionRemote
import dk.bjarkebjarke.tally.testing.FakeMinVersionStore
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// trace: M2-79.2
// trace: M1-27 START-01.1 START-01.2
// trace: M2-45 START-01.5

/** R1-04: the real update gate compares the minimum with this build's version code (app/build.gradle.kts). */
@RunWith(RobolectricTestRunner::class)
class GateModuleTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** The gate's answer once the fetched minimum is in: the fakes answer at once. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun required(min: Long?) =
        runBlocking {
            val gate =
                GateModule.updateGate(context, FakeMinVersionRemote(min), FakeMinVersionStore(), UpdateRechecks())
            val seen = mutableListOf<Boolean>()
            val reading = launch(UnconfinedTestDispatcher()) { gate.updateRequired().collect { seen += it } }
            reading.cancel()
            seen.last()
        }

    @Test
    fun aMinimumAboveTheInstalledVersionRequiresAnUpdate() {
        required(INSTALLED + 1) shouldBe true
        required(Long.MAX_VALUE) shouldBe true
    }

    // M2-79: the app's gate is rechecked, so an ask reads the minimum again.
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun anAskReadsTheMinimumAgain() {
        runBlocking {
            var live = INSTALLED
            val rechecks = UpdateRechecks()
            val gate = GateModule.updateGate(context, { Result.success(live) }, FakeMinVersionStore(), rechecks)
            val seen = mutableListOf<Boolean>()
            val reading = launch(UnconfinedTestDispatcher()) { gate.updateRequired().collect { seen += it } }
            live = INSTALLED + 1
            rechecks.ask()
            reading.cancel()
            seen shouldBe listOf(false, true)
        }
    }

    @Test
    fun theInstalledVersionAndBelowDoNotRequireOne() {
        required(INSTALLED) shouldBe false
        required(INSTALLED - 1) shouldBe false
        required(0L) shouldBe false
        required(null) shouldBe false
    }

    private companion object {
        const val INSTALLED = 1L
    }
}
