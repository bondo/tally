package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.session.SecondFactorResolver
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpCode

/** A [SecondFactorResolver] (M2-49.3.1) that answers [answer] and records each code's digits in [codes]. */
class FakeSecondFactorResolver(
    var answer: TotpAnswer = TotpAnswer.Done,
) : SecondFactorResolver {
    val codes = mutableListOf<String>()

    override suspend fun resolve(code: TotpCode): TotpAnswer {
        codes += code.digits
        return answer
    }
}
