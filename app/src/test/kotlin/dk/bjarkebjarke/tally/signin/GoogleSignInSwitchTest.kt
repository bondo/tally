package dk.bjarkebjarke.tally.signin

import dk.bjarkebjarke.tally.BuildConfig
import io.kotest.matchers.shouldBe
import org.junit.Test

/** M1-86 (owner decision 7110878938): v1 ships with the Google switch off; an app update turns it on (M3-O1..O3). */
class GoogleSignInSwitchTest {
    @Test
    fun theBuildSwitchIsOffInV1() {
        BuildConfig.GOOGLE_SIGN_IN_ENABLED shouldBe false
    }
}
