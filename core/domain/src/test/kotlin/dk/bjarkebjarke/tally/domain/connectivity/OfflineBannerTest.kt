package dk.bjarkebjarke.tally.domain.connectivity

import dk.bjarkebjarke.tally.testing.FakeConnectivity
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/** M2-35 (SYNC-01, OQ-14): the offline banner is shown exactly while the phone is offline, and says nothing else. */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineBannerTest :
    FunSpec({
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
        test("the bar stays after the network returns while a write is pending, and goes when it is sent") {
            runTest {
                val online = MutableStateFlow(false)
                val overdue = MutableStateFlow(true)
                val seen = mutableListOf<BannerState>()
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    bannerState(online, overdue).toList(seen)
                }
                online.value = true
                overdue.value = false
                seen shouldBe listOf(BannerState.Offline, BannerState.Waiting, BannerState.None)
            }
        }

        // M2-35.1 R1-02: online, every local write is pending until the server answers; that is no bar.
        test("online, no bar till a change is overdue, and offline shows at once also then") {
            runTest {
                val online = MutableStateFlow(true)
                val overdue = MutableStateFlow(false)
                val seen = mutableListOf<BannerState>()
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    bannerState(online, overdue).toList(seen)
                }
                online.value = false
                online.value = true
                overdue.value = true
                online.value = false
                online.value = true
                overdue.value = false
                seen shouldBe
                    listOf(
                        BannerState.None,
                        BannerState.Offline,
                        BannerState.None,
                        BannerState.Waiting,
                        BannerState.Offline,
                        BannerState.Waiting,
                        BannerState.None,
                    )
            }
        }
    })
