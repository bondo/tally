package dk.bjarkebjarke.tally.domain.session

import dk.bjarkebjarke.tally.testing.FakeTotpMultiFactor
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

private val setup = TotpSetup(TotpSecret.parse("ABCDEFGH234567")!!, "anna@example.com")
private val code = TotpCode.parse("123456")!!

class TotpMultiFactorTest :
    FunSpec({
        test("a start hands out the setup, and a correct code turns the factor on") {
            val fake = FakeTotpMultiFactor(setup)
            val start = fake.startEnrollment()
            start.answer shouldBe TotpAnswer.Done
            start.setup shouldBe setup
            fake.isEnrolled() shouldBe false
            fake.finishEnrollment(code) shouldBe TotpAnswer.Done
            fake.isEnrolled() shouldBe true
            fake.codes shouldBe listOf("123456")
        }

        test("a refused enrollment hands out no setup and cannot be finished") {
            val fake = FakeTotpMultiFactor(setup, startAnswer = TotpAnswer.EnrollmentRefused)
            val start = fake.startEnrollment()
            start.answer shouldBe TotpAnswer.EnrollmentRefused
            start.setup shouldBe null
            fake.finishEnrollment(code) shouldBe TotpAnswer.Failed
            fake.isEnrolled() shouldBe false
        }

        test("a wrong code leaves the factor off, and a later correct one turns it on") {
            val fake = FakeTotpMultiFactor(setup, finishAnswer = TotpAnswer.WrongCode)
            fake.startEnrollment()
            fake.finishEnrollment(code) shouldBe TotpAnswer.WrongCode
            fake.isEnrolled() shouldBe false
            fake.finishAnswer = TotpAnswer.Done
            fake.finishEnrollment(code) shouldBe TotpAnswer.Done
            fake.isEnrolled() shouldBe true
        }

        test("a finish without a start fails") {
            FakeTotpMultiFactor(setup).finishEnrollment(code) shouldBe TotpAnswer.Failed
        }

        test("turning off clears the factor only when it succeeds") {
            val fake = FakeTotpMultiFactor(setup, unenrollAnswer = TotpAnswer.RecentLoginRequired, enrolled = true)
            fake.unenroll() shouldBe TotpAnswer.RecentLoginRequired
            fake.isEnrolled() shouldBe true
            fake.unenrollAnswer = TotpAnswer.Done
            fake.unenroll() shouldBe TotpAnswer.Done
            fake.isEnrolled() shouldBe false
        }

        test("every call is recorded in order") {
            val fake = FakeTotpMultiFactor(setup)
            fake.startEnrollment()
            fake.finishEnrollment(code)
            fake.unenroll()
            fake.steps shouldBe listOf("startEnrollment", "finishEnrollment", "unenroll")
        }
    })
