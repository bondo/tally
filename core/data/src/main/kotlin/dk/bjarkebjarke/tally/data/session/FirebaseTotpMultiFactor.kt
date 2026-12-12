package dk.bjarkebjarke.tally.data.session

import com.google.firebase.FirebaseException
import dk.bjarkebjarke.tally.domain.session.TotpAnswer

/** Firebase's exception as a [TotpAnswer]. */
internal fun totpAnswer(failure: FirebaseException): TotpAnswer =
    failure.message?.let { TotpAnswer.Failed } ?: TotpAnswer.Failed
