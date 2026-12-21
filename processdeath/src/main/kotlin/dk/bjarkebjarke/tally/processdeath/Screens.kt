package dk.bjarkebjarke.tally.processdeath

import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import dk.bjarkebjarke.tally.testing.android.fieldsAfterRecreate
import dk.bjarkebjarke.tally.testing.android.pollUntil

// M2-65: what the dialogs and sheets need beyond the tagged screens. They have no resource ids, so a field is found
// by its place among the text fields on screen and a button by its text.
private val FIELD = By.clazz("android.widget.EditText")
private const val CHOICE_DEPTH = 3

// The tags of app/src/main (EmailSignInScreen.kt, HomeScreen.kt).
private const val SIGN_IN_EMAIL_BUTTON_TAG = "signin_email_button"
private const val SIGN_IN_EMAIL_TAG = "email_signin_email"
private const val SIGN_IN_PASSWORD_TAG = "email_signin_password"
private const val SIGN_IN_BUTTON_TAG = "email_signin_button"
private const val HOME_TAG = "home"

/** Signs the seeded [owner] in through the real email sign-in screens (M2-42's route) and waits for the home. */
fun AppDriver.signIn(owner: SeededOwner) {
    click(SIGN_IN_EMAIL_BUTTON_TAG)
    type(SIGN_IN_EMAIL_TAG, owner.email)
    type(SIGN_IN_PASSWORD_TAG, owner.password)
    click(SIGN_IN_BUTTON_TAG)
    tag(HOME_TAG)
}

/** The text fields on screen in order, as the screen shows them. */
fun AppDriver.fieldTexts(): List<String> = device.findObjects(FIELD).map { it.text.orEmpty() }

/**
 * The text fields on screen once the screen shows some (#1101: right after a rotation the rebuilt dialog can show
 * none for a moment).
 */
fun AppDriver.fieldTextsAfterRecreate(): List<String> =
    fieldsAfterRecreate(AppDriver.UI_MS, RealClock) { runCatching { fieldTexts() }.getOrDefault(emptyList()) }

/** Types [text] into the [index]th text field on screen, and reads it back (#1057). */
fun AppDriver.typeInField(
    index: Int,
    text: String,
) {
    val found = device.wait(Until.findObjects(FIELD), AppDriver.UI_MS).orEmpty()
    val field = found.getOrNull(index) ?: error("No text field $index; the screen showed: ${device.windowSummary()}")
    field.text = text
    val shown =
        pollUntil(AppDriver.UI_MS, RealClock, { runCatching { fieldTexts().getOrNull(index) }.getOrNull() }) {
            it == text
        }
    checkNotNull(shown) { "Field $index did not show \"$text\"; it showed ${fieldTexts()}" }
}

/** Waits for [text] on screen; its node. */
fun AppDriver.text(text: String): UiObject2 = await(By.text(text), "the text \"$text\"")

/** Whether the choice labelled [label] is the selected one (a radio row: the node or a parent is checked). */
fun AppDriver.isChosen(label: String): Boolean {
    var node: UiObject2? = await(By.textContains(label), "the choice \"$label\"")
    repeat(CHOICE_DEPTH) {
        if (node?.isChecked == true || node?.isSelected == true) return true
        node = node?.parent
    }
    return false
}

private const val BUTTON_SHOWN_MS = 3_000L

/**
 * Clicks the button labelled [label]. A sheet that has the keyboard open (a restored one takes focus at once) can have
 * its buttons below what is on screen; the sheet is then scrolled until the button shows (CI run 50382500174).
 */
fun AppDriver.clickReachable(label: String) {
    val shown = By.text(label)
    if (!device.wait(Until.hasObject(shown), BUTTON_SHOWN_MS)) {
        device.findObjects(By.scrollable(true)).forEach { it.scrollUntil(Direction.DOWN, Until.hasObject(shown)) }
    }
    clickText(label)
}
