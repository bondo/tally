package dk.bjarkebjarke.tally.signin

import dk.bjarkebjarke.tally.BuildConfig
import io.kotest.matchers.shouldBe
import org.junit.Test

/**
 * M1-154 (owner decision 7272832415 item 3): v1 ships with the Google switch on (M1-86's switch).
 * The off state stays a tested parameter (M1-139).
 */
class GoogleSignInSwitchTest {
    @Test
    fun theBuildSwitchIsOnInV1() {
        BuildConfig.GOOGLE_SIGN_IN_ENABLED shouldBe true
    }
}
