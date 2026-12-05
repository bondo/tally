package dk.bjarkebjarke.tally.domain.household

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.security.SecureRandom

private const val ALNUM = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
private const val CODE = "Kq3ZtW9xLm2RbV7nPc4D_Zx8Qw1Er5Ty3Ui7Op9As2D"
private const val LINK = "https://tally.bjarkebjarke.dk/invite/$CODE"

private val householdIds = Arb.string(20..20, Arb.element(ALNUM.toList()).map { Codepoint(it.code) })

/** M1-20.1 (HH-03): the invite link the share sheet sends and the app opens, one format in both directions. */
class InviteLinkTest :
    FunSpec({
        test("the link of a code is the tally host, /invite/ and the code") {
            InviteLink.of(CODE) shouldBe LINK
        }

        test("a link made from any new code reads back as that code") {
            val random = SecureRandom()
            checkAll(householdIds) { householdId ->
                val code = Invites.newCode(householdId, random)
                InviteLink.code(InviteLink.of(code)) shouldBe code
            }
        }

        test("a link that is not exactly the tally host, https and one well-formed code names no code") {
            listOf(
                "http://tally.bjarkebjarke.dk/invite/$CODE",
                "https://tally.bjarkebjarke.dk.evil.example/invite/$CODE",
                "https://evil.example/invite/$CODE",
                "https://tally.bjarkebjarke.dk@evil.example/invite/$CODE",
                "https://tally.bjarkebjarke.dk/join/$CODE",
                "https://tally.bjarkebjarke.dk/invite/$CODE/",
                "https://tally.bjarkebjarke.dk/invite/$CODE/more",
                "https://tally.bjarkebjarke.dk/invite/$CODE?x=1",
                "https://tally.bjarkebjarke.dk/invite/$CODE#x",
                "https://tally.bjarkebjarke.dk/invite/${CODE.dropLast(1)}",
                "https://tally.bjarkebjarke.dk/invite/${CODE}x",
                "https://tally.bjarkebjarke.dk/invite/${CODE.replace('_', '.')}",
                "https://tally.bjarkebjarke.dk/invite/",
                "https://tally.bjarkebjarke.dk/invite/../$CODE",
                "https://tally.bjarkebjarke.dk:8443/invite/$CODE",
                "tally.bjarkebjarke.dk/invite/$CODE",
                "",
            ).forEach { InviteLink.code(it) shouldBe null }
        }

        test("a null link names no code") {
            InviteLink.code(null) shouldBe null
        }
    })
