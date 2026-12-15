package dk.bjarkebjarke.tally.domain.connectivity

import dk.bjarkebjarke.tally.testing.FakeConnectivity
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/** M2-35 (SYNC-01, OQ-14): the offline banner is shown exactly while the phone is offline, and says nothing else. */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineBannerTest :
    FunSpec({
        test("the banner shows while offline and goes when online") {
            offlineBanner(flowOf(true, false, true)).toList() shouldBe listOf(false, true, false)
        }

        test("a repeated state is not repeated") {
            offlineBanner(flowOf(false, false, true, true, true, false)).toList() shouldBe listOf(true, false, true)
        }

        test("no connectivity report shows no banner") {
            offlineBanner(flowOf()).toList() shouldBe emptyList()
        }

        test("the banner is the negation of online, with repeats dropped") {
            checkAll(Arb.list(Arb.boolean(), 0..30)) { reports ->
                val expected =
                    reports.map { !it }.fold(emptyList<Boolean>()) { acc, v ->
                        if (acc.lastOrNull() ==
                            v
                        ) {
                            acc
                        } else {
                            acc + v
                        }
                    }
                offlineBanner(flowOf(*reports.toTypedArray())).toList() shouldBe expected
            }
        }

        test("the fake reports its current state first, then each change") {
            runTest {
                val fake = FakeConnectivity(online = false)
                val seen = mutableListOf<Boolean>()
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { fake.updates().toList(seen) }
                fake.online = true
                fake.online = false
                seen shouldBe listOf(false, true, false)
            }
        }
    })
