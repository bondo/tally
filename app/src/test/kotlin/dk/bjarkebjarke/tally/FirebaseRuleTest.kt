package dk.bjarkebjarke.tally

import dk.bjarkebjarke.tally.data.session.FirestoreSession
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicBoolean

// trace: M2-167

/**
 * #1295: a Firestore instance outlives the test that started it (the default FirebaseApp is the test JVM's, with the
 * first test's database file), and a second client on that file panics with "Internal error in Cloud Firestore" in
 * whichever test then runs. So [FirebaseRule] ends the instance, and returns only once the database is released.
 * By reflection: the app has no Firestore on its classpath.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class FirebaseRuleTest {
    @Test
    fun theFirestoreATestStartedIsClosedWhenTheTestEnds() {
        lateinit var instance: Any
        runUnderTheRule {
            instance = startFirestore()
            isClosed(instance).shouldBeFalse()
        }
        isClosed(instance).shouldBeTrue()
    }

    @Test
    fun aFailingTestsFirestoreIsClosedTooAndItsFailureStays() {
        lateinit var instance: Any
        shouldThrow<AssertionError> {
            runUnderTheRule {
                instance = startFirestore()
                throw AssertionError("the test failed")
            }
        }
        isClosed(instance).shouldBeTrue()
    }

    /** A terminate() nobody waits for leaves the database locked under the next client: the panic of #1295. */
    @Test
    fun closingReturnsOnlyAfterTheInstanceHasStopped() {
        val stopped = AtomicBoolean()
        runUnderTheRule {
            val queue = queueOf(startFirestore())
            val slow =
                Runnable {
                    Thread.sleep(SLOW_MS)
                    stopped.set(true)
                }
            queue.javaClass.getMethod("enqueueAndForget", Runnable::class.java).invoke(queue, slow)
        }
        stopped.get().shouldBeTrue()
    }

    /**
     * After a panic terminate() never completes, so a close that just waits would hang the run and hide the error. It
     * gives up and throws the panic, with its cause. The instance is panicked before it opens its database, so it
     * leaves no lock behind for the tests after this one.
     */
    @Test(timeout = HUNG_MS)
    fun closingAPanickedInstanceFailsWithTheCauseAndDoesNotHang() {
        val session = FirestoreSession()
        val queue = queueOf(instanceOf(session))
        queue.javaClass.getMethod("panic", Throwable::class.java).invoke(queue, IllegalStateException(CAUSE))
        val failure = shouldThrow<RuntimeException> { closeFirestore(session, PANIC_LIMIT_MS) }
        // The message ends with the SDK's version.
        failure.message shouldStartWith "Internal error in Cloud Firestore"
        failure.cause?.message shouldBe CAUSE
    }

    private fun runUnderTheRule(test: () -> Unit) {
        val statement =
            object : Statement() {
                override fun evaluate() = test()
            }
        FirebaseRule().apply(statement, Description.EMPTY).evaluate()
    }

    /** The app's own instance, with its client started by a read (which the test network block fails). */
    private fun startFirestore(): Any {
        val instance = instanceOf(FirestoreSession())
        val document = instance.javaClass.getMethod("document", String::class.java).invoke(instance, "config/app")!!
        document.javaClass.getMethod("get").invoke(document)
        return instance
    }

    private fun instanceOf(session: FirestoreSession): Any {
        val newInstance = session.javaClass.getDeclaredField("newInstance").apply { isAccessible = true }
        return checkNotNull((newInstance.get(session) as () -> Any?)())
    }

    private fun isClosed(instance: Any): Boolean =
        try {
            instance.javaClass.getMethod("waitForPendingWrites").invoke(instance)
            false
        } catch (expected: InvocationTargetException) {
            expected.cause is IllegalStateException
        }

    private fun queueOf(instance: Any): Any {
        val field = instance.javaClass.getDeclaredField("clientProvider").apply { isAccessible = true }
        val provider = field.get(instance)!!
        val getter = provider.javaClass.getDeclaredMethod("getAsyncQueue").apply { isAccessible = true }
        return getter.invoke(provider)!!
    }

    private companion object {
        const val SLOW_MS = 500L
        const val PANIC_LIMIT_MS = 1_000L
        const val HUNG_MS = 60_000L
        const val CAUSE = "panicked on purpose"
    }
}
