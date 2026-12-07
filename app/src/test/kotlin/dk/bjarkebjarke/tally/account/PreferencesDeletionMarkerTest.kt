package dk.bjarkebjarke.tally.account

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.coroutines.CoroutineContext

private const val FILE = "deletion_marker"

/** M1-32.4: the deletion marker survives a restart, one uid at a time, until it is deleted. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PreferencesDeletionMarkerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun TestScope.marker(
        io: CoroutineDispatcher = UnconfinedTestDispatcher(testScheduler),
        on: Context = context,
    ) = PreferencesDeletionMarker(on, io)

    @Test
    fun aSavedMarkerIsReadBackByANewStoreAndAnotherUidReplacesIt() =
        runTest {
            marker().uid() shouldBe null
            marker().save("me") shouldBe true
            marker().uid() shouldBe "me"
            marker().save("other") shouldBe true
            marker().uid() shouldBe "other"
        }

    @Test
    fun aDeletedMarkerIsGoneAlsoForANewStore() =
        runTest {
            marker().delete() shouldBe true // with no marker, too
            marker().save("me")
            marker().delete() shouldBe true
            marker().uid() shouldBe null
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).all shouldBe emptyMap()
        }

    /** A write that fails answers false: no deletion starts unmarked, and the sign-out fails as a failed clear does. */
    @Test
    fun aSaveOrDeleteWhoseWriteFailsAnswersFalse() =
        runTest {
            marker().save("me")
            val failing = marker(on = FailingDisk(context))
            failing.save("other") shouldBe false
            failing.delete() shouldBe false
        }

    @Test
    fun readsAndWritesRunOnTheInjectedDispatcher() =
        runTest {
            var dispatched = 0
            val io =
                object : CoroutineDispatcher() {
                    override fun dispatch(
                        context: CoroutineContext,
                        block: Runnable,
                    ) {
                        dispatched++
                        block.run()
                    }
                }
            val marker = marker(io)
            marker.save("me")
            dispatched shouldBe 1
            marker.uid() shouldBe "me"
            dispatched shouldBe 2
            marker.delete()
            dispatched shouldBe 3
        }
}

/** A context whose preferences cannot be written: every commit answers false, as Android's does then. */
private class FailingDisk(
    context: Context,
) : ContextWrapper(context) {
    override fun getSharedPreferences(
        name: String,
        mode: Int,
    ): SharedPreferences {
        val real = baseContext.getSharedPreferences(name, mode)
        return object : SharedPreferences by real {
            override fun edit(): SharedPreferences.Editor = FailingEditor(real.edit())
        }
    }
}

/** An editor whose write to disk fails: [commit] answers false, as Android's does when the file cannot be written. */
private class FailingEditor(
    private val real: SharedPreferences.Editor,
) : SharedPreferences.Editor by real {
    override fun putString(
        key: String?,
        value: String?,
    ): SharedPreferences.Editor = apply { real.putString(key, value) }

    override fun clear(): SharedPreferences.Editor = apply { real.clear() }

    override fun commit() = false
}
