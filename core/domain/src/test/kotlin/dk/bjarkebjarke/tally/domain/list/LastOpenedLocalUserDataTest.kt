package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.session.SignedOutCleanup
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.sessionEnds
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.set
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

// trace: M2-26

private val ids = Arb.string(1..8)

/** M2-26 (L18, privacy Q13): the last-opened times are app-private, pruned to visible lists, gone at sign-out. */
@OptIn(ExperimentalCoroutinesApi::class)
class LastOpenedLocalUserDataTest :
    FunSpec({
        test("clear: the phone's data, then the times, also after a failed clear; false if either failed") {
            checkAll(Arb.boolean(), Arb.boolean(), Arb.set(ids, 0..5)) { clearFails, deleteFails, opened ->
                val steps = mutableListOf<String>()
                val store = FakeLastOpenedStore(opened.associateWith { 7L }, deleteFails = deleteFails, steps = steps)
                store.filters = opened.associateWith { ItemFilter.HAVE } // M2-170: they go with the times
                val userData = LastOpenedLocalUserData(FakeLocalUserData(clearFails = clearFails, steps = steps), store)

                userData.clear() shouldBe (!clearFails && !deleteFails)

                steps shouldBe listOf("clear", "cleared", "clearLastOpened")
                store.times shouldBe if (deleteFails) opened.associateWith { 7L } else emptyMap()
                store.filters.keys shouldBe if (deleteFails) opened else emptySet()
            }
        }

        test("a sign-out Firebase made by itself leaves no entry (SignedOutCleanup)") {
            runTest {
                val store = FakeLastOpenedStore(mapOf("groceries" to 5L))
                store.filters = mapOf("groceries" to ItemFilter.MISSING)
                val session = FakeSessionState(signedIn = true)
                val userData = LastOpenedLocalUserData(FakeLocalUserData(), store)
                SignedOutCleanup(session, userData, backgroundScope, sessionEnds()).start()
                runCurrent()
                store.times shouldBe mapOf("groceries" to 5L)

                session.signedIn = false
                runCurrent()

                store.times shouldBe emptyMap()
                store.filters shouldBe emptyMap()
            }
        }
    })
