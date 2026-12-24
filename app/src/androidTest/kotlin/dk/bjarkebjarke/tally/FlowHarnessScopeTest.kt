package dk.bjarkebjarke.tally

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.util.concurrent.atomic.AtomicBoolean

// trace: M2-242

/**
 * #1466: when a flow test ends, the harness has waited for everything in its graph's application scope, also work
 * that goes on after the cancel. A clear that runs into the next test can ask the process's one Firestore registry
 * for an instance that test has started (its graph's, or the one the harness terminates at its start). The rule outside
 * the harness looks right after it returns. It shows that the harness waits, not the crash itself.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class FlowHarnessScopeTest {
    private val ended = AtomicBoolean(false)

    @get:Rule(order = 0)
    val workEnded =
        TestRule { base: Statement, _: Description ->
            object : Statement() {
                override fun evaluate() {
                    base.evaluate()
                    assertTrue("the application scope's work had ended", ended.get())
                }
            }
        }

    @get:Rule(order = 1)
    val harness = FlowHarnessRule(HiltAndroidRule(this))

    @Test
    fun workThatGoesOnAfterTheCancelHasEndedWhenTheHarnessReturns() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val graph = EntryPointAccessors.fromApplication(app, AppSetUpEntryPoint::class.java)
        graph.applicationScope().launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    delay(AFTER_CANCEL_MILLIS)
                    ended.set(true)
                }
            }
        }
    }

    private companion object {
        const val AFTER_CANCEL_MILLIS = 1_000L
    }
}
