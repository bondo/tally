package dk.bjarkebjarke.tally.domain.session

import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeSecondFactorResolver
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

private fun TotpAnswer.expected(): SecondFactorResult =
    when (this) {
        TotpAnswer.Done -> SecondFactorResult.Done
        TotpAnswer.WrongCode -> SecondFactorResult.WrongCode
        TotpAnswer.TooManyAttempts -> SecondFactorResult.TooManyAttempts
        TotpAnswer.NoConnection -> SecondFactorResult.NeedsConnection
        TotpAnswer.NotSignedIn -> SecondFactorResult.Expired
        TotpAnswer.RecentLoginRequired, TotpAnswer.EnrollmentRefused, TotpAnswer.Failed -> SecondFactorResult.Failed
    }

class SecondFactorTest :
    FunSpec({
        test("each answer of the resolver is its own result") {
            for (answer in TotpAnswer.entries) {
                val resolver = FakeSecondFactorResolver(answer)
                withClue(answer.name) {
                    SecondFactor(FakeConnectivity(true), resolver).submit("123456") shouldBe answer.expected()
                }
                resolver.codes shouldBe listOf("123456")
            }
        }

        test("anything but six digits is a wrong code and asks nobody") {
            checkAll(Arb.string(0..12).filter { TotpCode.parse(it) == null }) { text ->
                val resolver = FakeSecondFactorResolver()
                SecondFactor(FakeConnectivity(true), resolver).submit(text) shouldBe SecondFactorResult.WrongCode
                resolver.codes.shouldBeEmpty()
            }
        }

        test("offline it needs a connection and asks nobody") {
            val resolver = FakeSecondFactorResolver()
            SecondFactor(FakeConnectivity(false), resolver).submit("123456") shouldBe SecondFactorResult.NeedsConnection
            resolver.codes.shouldBeEmpty()
        }

        test("a wrong code is a wrong code also offline: the code is checked before the connection") {
            val resolver = FakeSecondFactorResolver()
            SecondFactor(FakeConnectivity(false), resolver).submit("12345") shouldBe SecondFactorResult.WrongCode
            resolver.codes.shouldBeEmpty()
        }

        test("a code typed in groups reaches the resolver as six digits") {
            val resolver = FakeSecondFactorResolver()
            SecondFactor(FakeConnectivity(true), resolver).submit(" 123 456 ") shouldBe SecondFactorResult.Done
            resolver.codes shouldBe listOf("123456")
        }
    })
