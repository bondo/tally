package dk.bjarkebjarke.tally.data.account

import com.google.firebase.FirebaseException
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

// trace: M2-315.1 AUTH-04.1
@OptIn(ExperimentalCoroutinesApi::class)
class UsersDocNameTest {
    private val noDoc = UsersDocName(exists = false, named = false)
    private val unnamed = UsersDocName(exists = true, named = false)
    private val named = UsersDocName(exists = true, named = true)

    @Test
    fun `a doc that is there, or no answer about it, asks nothing about the account`() =
        runTest {
            for ((doc, saved) in listOf(named to true, unnamed to false, null to false)) {
                flowOf(doc).nameSaved(AGAIN_MS) { error("asked") }.toList() shouldBe listOf(saved)
            }
        }

    @Test
    fun `with no doc the account is asked about before the name step and once more after the wait`() =
        runTest {
            var asked = 0
            val seen = mutableListOf<Pair<Boolean, Int>>()
            val source = MutableSharedFlow<UsersDocName?>()
            val job =
                launch {
                    source.nameSaved(AGAIN_MS) { ++asked > 0 }.collect { seen += it to asked }
                }
            runCurrent()
            source.emit(noDoc)
            runCurrent()
            seen shouldBe listOf(false to 1)
            advanceTimeBy(AGAIN_MS - 1)
            asked shouldBe 1
            advanceTimeBy(AGAIN_MS * 3)
            asked shouldBe 2
            job.cancel()
        }

    // M2-414 R1-01: the users doc listener also tells of a change of the snapshot's metadata alone.
    @Test
    fun `no doc told of again asks nothing more, during the ask or during the wait`() =
        runTest {
            var asked = 0
            val seen = mutableListOf<Boolean>()
            val source = MutableSharedFlow<UsersDocName?>()
            val job =
                launch {
                    source
                        .nameSaved(AGAIN_MS) {
                            asked++
                            delay(ANSWER_MS)
                            true
                        }.collect { seen += it }
                }
            runCurrent()
            source.emit(noDoc)
            advanceTimeBy(ANSWER_MS / 2)
            source.emit(noDoc)
            advanceTimeBy(ANSWER_MS)
            source.emit(noDoc)
            advanceTimeBy(AGAIN_MS * 3)
            asked shouldBe 2
            seen shouldBe listOf(false)
            job.cancel()
        }

    @Test
    fun `a phone the ask signed out gets no name step from it and is not asked again`() =
        runTest {
            var asked = 0
            val seen =
                flowOf(noDoc)
                    .nameSaved(AGAIN_MS) {
                        asked++
                        false
                    }.toList()
            seen shouldBe emptyList()
            asked shouldBe 1
        }

    @Test
    fun `a name saved during the wait ends it`() =
        runTest {
            var asked = 0
            val seen = mutableListOf<Boolean>()
            val source = MutableSharedFlow<UsersDocName?>()
            val job = launch { source.nameSaved(AGAIN_MS) { ++asked > 0 }.collect { seen += it } }
            runCurrent()
            source.emit(noDoc)
            runCurrent()
            source.emit(named)
            advanceTimeBy(AGAIN_MS * 2)
            seen shouldBe listOf(false, true)
            asked shouldBe 1
            job.cancel()
        }

    @Test
    fun `no answer about the account is waited for only so long`() =
        runTest {
            askWithinLimit { awaitCancellation() }
            currentTime shouldBe ASK_MS
        }

    @Test
    fun `an answer that is an error of Firebase ends the ask`() =
        runTest {
            // The constructor with a message calls android.text.TextUtils, which a JVM test does not have.
            @Suppress("DEPRECATION") // justified: the only constructor a JVM test can call
            askWithinLimit { throw object : FirebaseException() {} }
            currentTime shouldBe 0
        }

    private companion object {
        const val AGAIN_MS = 5_000L
        const val ANSWER_MS = 1_000L
    }
}
