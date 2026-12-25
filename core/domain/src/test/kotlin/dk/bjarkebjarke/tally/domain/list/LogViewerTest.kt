package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import java.time.Instant

// trace: M3-24.2 LIST-08.3 LIST-08.7 LIST-08.8

private const val CREATOR = "creator"

private fun t(ms: Long): Instant = Instant.ofEpochMilli(ms)

/** A list shared at 20 with its creator, Anna (joined at 0) and Bo (joined at 50), as [me] sees it. */
private fun shared(me: String) = LogViewer(me, CREATOR, t(20), mapOf(CREATOR to t(0), "anna" to t(0), "bo" to t(50)))

class LogViewerTest :
    FunSpec({
        test("my own changes are mine, a current member's and the creator's have their name") {
            shared("anna").who("anna", t(30)) shouldBe Who.Me
            shared("anna").who("bo", t(60)) shouldBe Who.Member("bo")
            shared("anna").who(CREATOR, t(30)) shouldBe Who.Member(CREATOR)
        }

        test("a closed log and one of someone who is no member name nobody") {
            shared(CREATOR).who(null, t(30)) shouldBe Who.Nobody
            shared(CREATOR).who("left", t(30)) shouldBe Who.Nobody
        }

        test("a member is named from the later of when they joined and the share, unsent changes too") {
            shared(CREATOR).who("anna", t(19)) shouldBe Who.Nobody
            shared(CREATOR).who("anna", t(20)) shouldBe Who.Member("anna")
            shared("bo").who("bo", t(49)) shouldBe Who.Nobody
            shared("bo").who("bo", t(50)) shouldBe Who.Me
            shared("bo").who("bo", null) shouldBe Who.Me
        }

        test("the creator's changes have their name from before the share and after it stops") {
            shared(CREATOR).who(CREATOR, t(5)) shouldBe Who.Me
            val stopped = LogViewer(CREATOR, CREATOR, t(20), emptyMap())
            stopped.who(CREATOR, t(30)) shouldBe Who.Me
            stopped.who("anna", t(30)) shouldBe Who.Nobody
        }

        test("a list whose creator is gone names no closed log") {
            LogViewer("anna", null, t(0), emptyMap()).who(null, t(5)) shouldBe Who.Nobody
        }

        test("nobody who is no member is ever named, whoever looks and whenever the change was") {
            checkAll(Arb.element(CREATOR, "anna", "bo"), Arb.long(0L..100L).orNull()) { me, at ->
                shared(me).who("left", at?.let(::t)) shouldBe Who.Nobody
                shared(me).who(null, at?.let(::t)) shouldBe Who.Nobody
            }
        }

        test("the creator reads every log whole, a member their own open one") {
            shared(CREATOR).range("anna", null) shouldBe LogRange.Whole
            shared(CREATOR).range(null, t(1)) shouldBe LogRange.Whole
            shared("anna").range("anna", null) shouldBe LogRange.Whole
        }

        test("a member reads another log from the share on, a closed one only if it closed since then") {
            shared("anna").range(CREATOR, null) shouldBe LogRange.Since(t(20))
            shared("anna").range(null, null) shouldBe LogRange.Since(t(20))
            shared("anna").range(null, t(20)) shouldBe LogRange.Since(t(20))
            shared("anna").range(null, t(19)) shouldBe LogRange.None
            shared("anna").copy(historyFrom = null).range(CREATOR, null) shouldBe LogRange.None
        }
    })
