package dk.bjarkebjarke.tally.transition

import io.kotest.matchers.shouldBe
import org.junit.Test

// trace: M2-92 LIST-01.5

class HeldWhileRunningTest {
    @Test
    fun theFirstValueSeenWhileRunningIsKeptUntilItStops() {
        val hold = HeldWhileRunning<String>()
        hold.view("a", true) shouldBe "a"
        hold.view("b", true) shouldBe "a"
        hold.view("c", true) shouldBe "a"
        hold.view("c", false) shouldBe "c"
    }

    @Test
    fun withNoTransitionEveryValueShowsAtOnce() {
        val hold = HeldWhileRunning<String>()
        hold.view("a", false) shouldBe "a"
        hold.view("b", false) shouldBe "b"
    }

    @Test
    fun aValueNotHoldableShowsAtOnceAndReleasesTheHold() {
        val hold = HeldWhileRunning<String>(holdable = { it != "gone" })
        hold.view("a", true) shouldBe "a"
        hold.view("gone", true) shouldBe "gone"
        hold.view("b", true) shouldBe "b" // a new hold starts from the next value
        hold.view("c", true) shouldBe "b"
    }

    @Test
    fun aSecondTransitionHoldsItsOwnFirstValue() {
        val hold = HeldWhileRunning<String>()
        hold.view("a", true) shouldBe "a"
        hold.view("b", false) shouldBe "b"
        hold.view("c", true) shouldBe "b"
        hold.view("d", true) shouldBe "b"
    }

    @Test
    fun theValueShownBeforeTheTransitionStartedIsTheOneHeld() {
        val hold = HeldWhileRunning<String>()
        hold.view("a", false) shouldBe "a"
        hold.view("b", true) shouldBe "a"
        hold.view("c", true) shouldBe "a"
        hold.view("c", false) shouldBe "c"
    }

    @Test
    fun aValueNotHoldableBeforeTheTransitionIsNotHeld() {
        val hold = HeldWhileRunning<String>(holdable = { it != "loading" })
        hold.view("loading", false) shouldBe "loading"
        hold.view("a", true) shouldBe "a"
        hold.view("b", true) shouldBe "a"
    }
}
