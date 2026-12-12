package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpCode
import dk.bjarkebjarke.tally.domain.session.TotpMultiFactor
import dk.bjarkebjarke.tally.domain.session.TotpSetup
import dk.bjarkebjarke.tally.domain.session.TotpStart

/**
 * A [TotpMultiFactor] (M2-49.2) whose calls answer what the test set last. A start answers [startAnswer] with [setup]
 * when that is [TotpAnswer.Done]; a finish answers [finishAnswer] and turns the factor on only for [TotpAnswer.Done]
 * after a start; an unenroll answers [unenrollAnswer] and turns it off only for [TotpAnswer.Done]. Each call appends
 * its name to [steps], and each finish's digits to [codes].
 */
class FakeTotpMultiFactor(
    private val setup: TotpSetup,
    var startAnswer: TotpAnswer = TotpAnswer.Done,
    var finishAnswer: TotpAnswer = TotpAnswer.Done,
    var unenrollAnswer: TotpAnswer = TotpAnswer.Done,
    var enrolled: Boolean = false,
    val steps: MutableList<String> = mutableListOf(),
) : TotpMultiFactor {
    val codes = mutableListOf<String>()
    private var started = false

    override suspend fun startEnrollment(): TotpStart {
        steps += "startEnrollment"
        started = startAnswer == TotpAnswer.Done
        return TotpStart(startAnswer, setup.takeIf { started })
    }

    override suspend fun finishEnrollment(code: TotpCode): TotpAnswer {
        steps += "finishEnrollment"
        codes += code.digits
        if (!started) return TotpAnswer.Failed
        if (finishAnswer == TotpAnswer.Done) enrolled = true
        return finishAnswer
    }

    override suspend fun isEnrolled(): Boolean {
        steps += "isEnrolled"
        return enrolled
    }

    override suspend fun unenroll(): TotpAnswer {
        steps += "unenroll"
        if (unenrollAnswer == TotpAnswer.Done) enrolled = false
        return unenrollAnswer
    }
}
