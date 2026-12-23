package dk.bjarkebjarke.tally.totp

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowToast

// trace: M2-168 AUTH-09.7

/** M2-168 (AUTH-09.7): handing the link to another app, and the key to the clipboard on an older Android. */
@RunWith(RobolectricTestRunner::class)
class TotpEnrolActionsTest {
    private val application = RuntimeEnvironment.getApplication()

    /** An app that answers the link but asks for a permission Tally lacks. */
    @Test
    fun anAppThatRefusesTheLinkIsNoApp() {
        val context =
            object : ContextWrapper(application) {
                override fun startActivity(intent: Intent) = throw SecurityException("not allowed")
            }
        openAuthenticatorApp(context, "otpauth://totp/a?secret=JBSWY3DP") shouldBe false
    }

    private fun copy() = copyTotpKey(application, "JBSW Y3DP")

    private fun clip() = (application.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip!!

    @Test
    fun beforeAndroid13TheKeyIsMarkedSensitiveAndAToastSaysItWasCopied() {
        copyTotpKey(application, "JBSW Y3DP", sdk = 32)
        clip().description.extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) shouldBe true
        ShadowToast.getTextOfLatestToast() shouldBe "Key copied"
    }

    /** The boundary: Android 13 is the first with the system's own preview. */
    @Test
    fun onAndroid13ItselfNoToastIsShown() {
        copyTotpKey(application, "JBSW Y3DP", sdk = 33)
        ShadowToast.shownToastCount() shouldBe 0
    }

    @Test
    fun fromAndroid13TheSystemSaysItSoNoToastIsShown() {
        copy()
        ShadowToast.shownToastCount() shouldBe 0
    }
}
