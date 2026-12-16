package dk.bjarkebjarke.tally.domain.connectivity

import dk.bjarkebjarke.tally.testing.FakeConnectivity
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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

        // M2-35.1: the bar stays until the waiting changes are sent (wireframe 06), with its own wording while online.
        test("offline wins over waiting; online shows waiting only while a change is unsent") {
            runTest {
                bannerState(flowOf(false), flowOf(false)).toList() shouldBe listOf(BannerState.Offline)
                bannerState(flowOf(false), flowOf(true)).toList() shouldBe listOf(BannerState.Offline)
                bannerState(flowOf(true), flowOf(true)).toList() shouldBe listOf(BannerState.Waiting)
                bannerState(flowOf(true), flowOf(false)).toList() shouldBe listOf(BannerState.None)
            }
        }

        test("the bar stays after the network returns while a write is pending, and goes when it is sent") {
            runTest {
                val online = MutableStateFlow(false)
                val unsent = MutableStateFlow(true)
                val seen = mutableListOf<BannerState>()
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    bannerState(online, unsent).toList(seen)
                }
                online.value = true
                unsent.value = false
                seen shouldBe listOf(BannerState.Offline, BannerState.Waiting, BannerState.None)
            }
        }

        test("no bar online with nothing pending, whatever the history") {
            checkAll(Arb.list(Arb.boolean(), 0..20)) { pendingReports ->
                runTest {
                    val unsent = MutableStateFlow(false)
                    val seen = mutableListOf<BannerState>()
                    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                        bannerState(flowOf(true), unsent).toList(seen)
                    }
                    pendingReports.forEach { unsent.value = it }
                    unsent.value = false
                    seen.last() shouldBe BannerState.None
                }
            }
        }
    })
