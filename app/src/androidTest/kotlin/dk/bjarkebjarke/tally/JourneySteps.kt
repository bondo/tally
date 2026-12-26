package dk.bjarkebjarke.tally

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.home.HOME_TAG
import dk.bjarkebjarke.tally.household.CREATE_HOUSEHOLD_BUTTON_TAG
import dk.bjarkebjarke.tally.household.INVITE_BUTTON_TAG
import dk.bjarkebjarke.tally.signin.CREATE_ACCOUNT_BUTTON_TAG
import dk.bjarkebjarke.tally.signin.SIGN_IN_BUTTON_TAG
import dk.bjarkebjarke.tally.signin.SIGN_IN_EMAIL_BUTTON_TAG
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import dk.bjarkebjarke.tally.testing.android.createFacts
import dk.bjarkebjarke.tally.testing.android.createMessageFact
import dk.bjarkebjarke.tally.testing.android.firestoreLogSince
import java.util.concurrent.TimeUnit

/**
 * M2-51 (owner decision 7576210653 item 1, F1, F5, F6): the journey's steps, each a named function so a failure names
 * its step; the lists journey (M2-52) reuses them. Nodes by string resource and tag, never English literals.
 */
class JourneySteps(
    private val compose: ComposeTestRule,
    private val context: Context,
    private val openLink: (Intent) -> Unit,
) {
    /** Sign-up through the email screens (AUTH-05) up to Check your email. */
    fun createAccount(
        email: String,
        password: String,
        name: String,
    ) {
        awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        compose.onNodeWithTag(SIGN_IN_EMAIL_BUTTON_TAG).performClick()
        awaitText(R.string.email_signin_create)
        compose.onNodeWithText(context.getString(R.string.email_signin_create)).performClick()
        awaitTag(CREATE_ACCOUNT_BUTTON_TAG)
        type(R.string.create_account_name, name)
        type(R.string.auth_email, email)
        type(R.string.auth_password, password)
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).performClick()
        awaitText(R.string.verify_title)
        // The sign-up is finished when its last network step, the verification email, is done (R1-02).
        await("the verification email") { AuthEmulator.oobCodes(email, VERIFY_EMAIL).isNotEmpty() }
    }

    /** The verified button before the link is opened: the user stays on Check your email (#195, Q2 A). */
    fun tapVerifiedBeforeTheLink() {
        compose.onNodeWithText(context.getString(R.string.verify_continue)).performClick()
        awaitText(R.string.verify_not_verified)
        compose.onNodeWithText(context.getString(R.string.verify_title)).assertExists()
        // The snackbar's own node fails the touch target check of the next action (ui job, M2-51): let it go first.
        await("the not-verified snackbar to go") { !has(R.string.verify_not_verified) }
    }

    /** Opens the verification link as a mail app would, then taps the verified button (AUTH-06). */
    fun verifyEmail(email: String) {
        AuthEmulator.openVerificationLink(AuthEmulator.oobCodes(email, VERIFY_EMAIL).last())
        compose.onNodeWithText(context.getString(R.string.verify_continue)).performClick()
    }

    /**
     * The name step (AUTH-12). Create account saves the typed name, so the gate may already be past it; when the step
     * does show, it is filled and saved. Either way the Lists screen follows.
     */
    fun saveNameIfAsked(name: String) {
        await("the name step or the home") { has(R.string.gate_name_title) || hasTag(HOME_TAG) }
        if (has(R.string.gate_name_title)) {
            type(R.string.create_account_name, name)
            compose.onNodeWithText(context.getString(R.string.gate_name_continue)).performClick()
        }
        awaitTag(HOME_TAG)
    }

    /** HH-01: the household screen from Lists, a name, Create household. */
    fun createHousehold(
        name: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        openHousehold()
        awaitTag(CREATE_HOUSEHOLD_BUTTON_TAG)
        type(R.string.household_name_label, name)
        val since = System.currentTimeMillis()
        compose.onNodeWithTag(CREATE_HOUSEHOLD_BUTTON_TAG).performClick()
        await("the tag \"$INVITE_BUTTON_TAG\"", timeoutMs, seen = { createFacts(since) }) { hasTag(INVITE_BUTTON_TAG) }
    }

    /** M2-228 (#1453): the create's log lines since [since] and the server's users doc. */
    fun createFacts(since: Long): String {
        // A failed read must not replace the timeout's own report.
        val log =
            runCatching {
                ParcelFileDescriptor
                    .AutoCloseInputStream(
                        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(
                            firestoreLogSince(since),
                        ),
                    ).use { it.readBytes().decodeToString() }
            }.getOrElse { "log not read: ${it.message}" }
        // The screen's message, as the CI summary cuts the screen's tree.
        val shown =
            createMessageFact(
                createFailed = has(R.string.household_create_failed),
                needsConnection = has(R.string.needs_connection),
                alreadyInHousehold = has(R.string.household_already),
            )
        return createFacts(log, "$shown; ${serverState()}")
    }

    /** Whether the create landed, and what the rules see of the user. A read that fails says so. */
    private fun serverState(): String {
        val user = FirebaseAuth.getInstance().currentUser ?: return "nobody is signed in"
        val doc =
            runCatching {
                val read = FirebaseFirestore.getInstance().document("users/${user.uid}").get(Source.SERVER)
                val found = Tasks.await(read, FACT_SECONDS, TimeUnit.SECONDS)
                "users doc name set: ${found.getString("name") != null}, " +
                    "householdId set: ${found.getString("householdId") != null}"
            }.getOrElse { "users doc not read: ${it.message}" }
        val verified =
            runCatching {
                Tasks.await(user.getIdToken(false), FACT_SECONDS, TimeUnit.SECONDS).claims["email_verified"]
            }.getOrElse { "not read: ${it.message}" }
        return "token email_verified now: $verified; $doc"
    }

    /**
     * HH-02: Invite someone, with the share sheet stubbed (Espresso-Intents, F6); the link is the one in the shared
     * text. Needs `Intents.init()` before the activity's start of the share.
     */
    fun inviteSomeone(): String {
        Intents.intending(hasAction(Intent.ACTION_CHOOSER)).respondWith(ActivityResult(Activity.RESULT_OK, null))
        // Intents holds every share since Intents.init(): wait for one more than before the click, read the newest.
        val before = shares().size
        compose.onNodeWithTag(INVITE_BUTTON_TAG).performClick()
        await("one more share") { shares().size > before }
        return LINK.find(shares().last())!!.value
    }

    /** Back to Lists from the household screen. */
    fun backToLists() {
        compose.onNodeWithContentDescription(context.getString(R.string.account_back)).performClick()
        awaitTag(HOME_TAG)
    }

    /** Account's Sign out, from Lists (AUTH-07). */
    fun signOutFromAccount() {
        compose.onNodeWithContentDescription(context.getString(R.string.account_open)).performClick()
        awaitText(R.string.account_title)
        compose.onNodeWithText(context.getString(R.string.account_sign_out)).performScrollTo().performClick()
        awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
    }

    /** Sign-in of an existing, verified account through the email screen (AUTH-06); lands on Lists. */
    fun signIn(
        email: String,
        password: String,
    ) {
        awaitTag(SIGN_IN_EMAIL_BUTTON_TAG)
        compose.onNodeWithTag(SIGN_IN_EMAIL_BUTTON_TAG).performClick()
        awaitTag(SIGN_IN_BUTTON_TAG)
        type(R.string.auth_email, email)
        type(R.string.auth_password, password)
        compose.onNodeWithTag(SIGN_IN_BUTTON_TAG).performClick()
        awaitTag(HOME_TAG)
    }

    /** LIST-02: Create list with a name and a type; the new list opens. */
    fun createList(
        name: String,
        collection: Boolean,
    ) {
        compose.onNodeWithText(context.getString(R.string.lists_create)).performClick()
        awaitText(R.string.new_list_title)
        type(R.string.new_list_name, name)
        if (collection) compose.onNodeWithText(context.getString(R.string.new_list_collection)).performClick()
        compose.onNodeWithText(context.getString(R.string.new_list_create)).performClick()
        awaitText(R.string.open_list_add_item)
    }

    /** ITEM-01: the add sheet on the open list with a name and, when given, a release year; Add, then Done. */
    fun addItem(
        name: String,
        releaseYear: Int? = null,
    ) {
        compose.onNodeWithText(context.getString(R.string.open_list_add_item)).performClick()
        awaitText(R.string.item_sheet_add)
        type(R.string.item_sheet_name, name)
        if (releaseYear != null) type(R.string.item_sheet_release_year, releaseYear.toString())
        clickWhenSettled(compose.onNodeWithText(context.getString(R.string.item_sheet_add)))
        // The item on the list, not the sheet's own field, which holds the typed name until the add is answered.
        await("the added item on the list") { anyNode(hasText(name) and !hasSetTextAction()) }
        compose.onNodeWithText(context.getString(R.string.item_sheet_done)).performClick()
        await("the add sheet's Done to go after adding \"$name\"") { !has(R.string.item_sheet_done) }
    }

    /**
     * M2-111 (#1196, cause a hypothesis): clicks [node] once it has stopped moving ([awaitSettled]). The item sheets
     * move with the keyboard outside Compose's idling; a click at bounds read before the move lands elsewhere.
     */
    fun clickWhenSettled(
        node: SemanticsNodeInteraction,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        awaitSettled(node, timeoutMs)
        node.performClick()
    }

    /** Waits until the bounds of [node] have been the same for [SETTLED_POLLS] polls. */
    fun awaitSettled(
        node: SemanticsNodeInteraction,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        var last: Rect? = null
        var same = 0
        val deadline = System.currentTimeMillis() + timeoutMs
        while (same < SETTLED_POLLS) {
            if (System.currentTimeMillis() >
                deadline
            ) {
                throw AssertionError("the node did not stop moving in $timeoutMs ms")
            }
            val now = node.fetchSemanticsNode().boundsInRoot
            same = if (now == last) same + 1 else 0
            last = now
            Thread.sleep(SETTLE_POLL_MS)
        }
    }

    /**
     * M2-107 (#1141): waits for [condition]; a timeout names [what] and the screen the wait saw (the tags and texts of
     * every root), so a flaky wait shows what the screen held instead of only that the time passed. What
     * [seen] answers, asked only at a timeout, comes before the screen (M2-125).
     */
    fun await(
        what: String,
        timeoutMs: Long = TIMEOUT_MS,
        seen: () -> String = { "" },
        condition: () -> Boolean,
    ) {
        try {
            compose.waitUntil(timeoutMs, condition)
        } catch (e: ComposeTimeoutException) {
            val saw = seen().let { if (it.isEmpty()) " " else "\n$it\n" }
            throw AssertionError(
                "timed out after $timeoutMs ms waiting for $what;${saw}screen:\n${screenForReport()}",
                e,
            )
        }
    }

    private fun screenForReport(): String =
        try {
            semanticsTree()
        } catch (e: IllegalStateException) {
            if (e.message?.contains(NO_HIERARCHY) != true) throw e
            "(no Compose hierarchy: the window is not attached or gone)"
        }

    /** Every Compose root's semantics tree (the sheet is a dialog, so a second root), unmerged, as text. */
    fun semanticsTree(): String =
        compose
            .onAllNodes(isRoot(), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .indices
            .joinToString("\n--- next root ---\n") {
                compose.onAllNodes(isRoot(), useUnmergedTree = true)[it].printToString(PRINT_DEPTH)
            }

    /** ITEM-04: ticks the item's I have it box on the open list. */
    fun tickHave(name: String) {
        haveBox(name).assertIsOff().performClick()
        // The checked state comes back through the Firestore listener, which Compose does not idle for (R1-01).
        val label = context.getString(R.string.open_list_have_it, name)
        await("the item's I have it box on") { anyNode(hasContentDescription(label) and isOn()) }
        haveBox(name).assertIsOn()
    }

    /** VIS-02: Share with household from the list menu, confirmed. */
    fun shareList() {
        // The server has the list: a share that overtakes its create is refused (#1434).
        Tasks.await(FirebaseFirestore.getInstance().waitForPendingWrites(), TIMEOUT_MS, TimeUnit.MILLISECONDS)
        compose.onNodeWithContentDescription(context.getString(R.string.open_list_menu)).performClick()
        compose.onNodeWithText(context.getString(R.string.open_list_share)).performClick()
        awaitText(R.string.share_list_confirm)
        compose.onNodeWithText(context.getString(R.string.share_list_confirm)).performClick()
        await("the share confirmation to go") { !has(R.string.share_list_confirm) }
    }

    /** Back to Lists from an open list. */
    fun backToListsFromList() {
        compose.onNodeWithContentDescription(context.getString(R.string.open_list_back)).performClick()
        awaitTag(HOME_TAG)
    }

    /** Opens a list from the Lists screen by its name. */
    fun openList(name: String) {
        awaitName(name)
        compose.onNodeWithText(name).performClick()
        awaitText(R.string.open_list_add_item)
    }

    fun awaitName(name: String) = await("the name \"$name\"") { hasExactText(name) }

    fun hasExactText(text: String) = anyNode(hasText(text))

    /** The I have it box of an item on the open list. */
    fun haveBox(name: String): SemanticsNodeInteraction =
        compose.onNodeWithContentDescription(context.getString(R.string.open_list_have_it, name))

    /** A tapped invite link: an `ACTION_VIEW` on MainActivity (PendingInvite). */
    fun openInviteLink(link: String) = openLink(Intent(Intent.ACTION_VIEW, Uri.parse(link)))

    fun openHousehold() {
        compose.onNodeWithContentDescription(context.getString(R.string.home_household)).performClick()
    }

    fun awaitText(res: Int) =
        await("the text of string resource ${context.resources.getResourceEntryName(res)}") {
            has(res)
        }

    fun awaitTag(
        tag: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) = await("the tag \"$tag\"", timeoutMs) { hasTag(tag) }

    fun text(res: Int): SemanticsNodeInteraction = compose.onNodeWithText(context.getString(res))

    fun has(res: Int) = anyNode(hasText(context.getString(res)))

    fun hasTag(tag: String) = anyNode(hasTestTag(tag))

    /**
     * M2-106 (#1135): a poll that finds no Compose hierarchy (the window is not attached yet or gone, as when
     * an invite link restarts MainActivity) is "not there yet"; thrown inside
     * `waitUntil` it would end the wait at once.
     */
    fun anyNode(matcher: SemanticsMatcher): Boolean =
        try {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        } catch (e: IllegalStateException) {
            if (e.message?.contains(NO_HIERARCHY) != true) throw e
            false
        }

    fun type(
        label: Int,
        text: String,
    ) = compose.onNode(hasText(context.getString(label)) and hasSetTextAction()).performTextInput(text)

    private fun shares(): List<String> =
        Intents
            .getIntents()
            .filter { it.action == Intent.ACTION_CHOOSER }
            .mapNotNull {
                it
                    .getParcelableExtra(
                        Intent.EXTRA_INTENT,
                        Intent::class.java,
                    )?.getStringExtra(Intent.EXTRA_TEXT)
            }

    companion object {
        const val TIMEOUT_MS = 20_000L
        private const val SETTLED_POLLS = 3
        private const val SETTLE_POLL_MS = 100L
        private const val FACT_SECONDS = 5L
        private const val NO_HIERARCHY = "No compose hierarchies found"
        private const val PRINT_DEPTH = 40
        const val VERIFY_EMAIL = "VERIFY_EMAIL"
        private val LINK = Regex("https://\\S+")
    }
}
