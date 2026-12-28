package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/** A [SignOut] that nothing asked for: none runs. */
internal fun idleSignOut() =
    SignOut(
        FakeConnectivity(),
        FakeLocalUserData(),
        FakeAuthentication(),
        FakeGoogleCredentials(),
        CoroutineScope(SupervisorJob()),
    )
