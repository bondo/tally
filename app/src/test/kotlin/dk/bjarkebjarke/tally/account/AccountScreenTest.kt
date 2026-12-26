package dk.bjarkebjarke.tally.account

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpRect
import dk.bjarkebjarke.tally.NoOpDeleteActions
import dk.bjarkebjarke.tally.NoOpExportActions
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// trace: M1-25 AUTH-03.3 AUTH-03.4
// trace: M1-48.3 AUTH-10.4
// trace: M2-49.5.5 AUTH-09.1 AUTH-09.5
// trace: M2-133
// trace: M2-181
// trace: M2-181.1

/** M1-25 (AUTH-03, wireframes 18, 39 and 45): the Account screen in English and Danish, its switch and its dialog. */
@RunWith(RobolectricTestRunner::class)
class AccountScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val profile = AccountProfile(name = "Sam Jensen", email = "sam@example.com")
    private val calls = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private var noBrowser = false
    private val uriHandler =
        object : UriHandler {
            override fun openUri(uri: String) {
                require(!noBrowser) { "No activity found to handle $uri" }
                opened += uri
            }
        }

    private fun show(
        state: AccountUiState = AccountUiState(profile),
        name: YourNameUiState = YourNameUiState(),
        household: HouseholdRow = HouseholdRow.Unread,
    ) = compose.setContent {
        CompositionLocalProvider(LocalUriHandler provides uriHandler) {
            TallyTheme(false) {
                AccountScreen(
                    state,
                    AccountActions(
                        onBack = { calls += "back" },
                        onSignOut = { calls += "signOut" },
                        onSignOutAnyway = { calls += "anyway" },
                        onCancel = { calls += "cancel" },
                        onFailureShown = { calls += "shown" },
                        onCrashReports = { calls += "crash:$it" },
                        onChangePassword = { calls += "changePassword" },
                        onPasswordChangedShown = { calls += "passwordChangedShown" },
                        onDeleteAccount = { calls += "deleteAccount" },
                        onTurnOnTwoStep = { calls += "turnOnTwoStep" },
                        onTurnOffTwoStep = {},
                        onTwoStepMessageShown = {},
                        onHousehold = { calls += "household" },
                    ),
                    name,
                    YourNameActions({}, {}, {}, {}),
                    deleteActions = NoOpDeleteActions,
                    exportActions = NoOpExportActions,
                    version = "1.0",
                    household = household,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "en")
    fun english() {
        show()
        compose.onNodeWithText("Sam Jensen").assertExists()
        compose.onNodeWithText("sam@example.com").assertExists()
        compose.onNodeWithText("Sign out").assertExists()
        compose.onNodeWithText("Removes your lists from this phone").assertExists()
        compose.onNodeWithText("Privacy policy").assertExists()
        compose.onNodeWithText("Change password").assertDoesNotExist() // M1-22.3: no password rows for Google only
    }

    /**
     * The label of every clickable node, in order: its text, else its content description. A clickable node with
     * neither fails the test instead of being left out, so an icon-only entry added later cannot slip past it.
     */
    private fun rowTitles(): List<String> =
        compose
            .onAllNodes(hasClickAction())
            .fetchSemanticsNodes()
            .map {
                it.config
                    .getOrNull(SemanticsProperties.Text)
                    ?.firstOrNull()
                    ?.text
                    ?: it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
                    ?: error("A clickable node has neither text nor content description: ${it.config}")
            }

    /** R1-01: an icon-only clickable (no text) is listed by its description, so such an entry could not slip past. */
    @Test
    @Config(qualifiers = "en")
    fun anIconOnlyClickableIsListedByItsDescription() {
        compose.setContent {
            Box(
                Modifier
                    .semantics { contentDescription = "Change email" }
                    .clickable {},
            )
        }
        rowTitles() shouldBe listOf("Change email")
    }

    /** AUTH-10.4: no row adds a sign-in method or changes the email; a password account's rows are exactly these. */
    @Test
    @Config(qualifiers = "en")
    fun aPasswordAccountHasNoAddMethodOrChangeEmailRow() {
        show(AccountUiState(AccountProfile(name = "Sam Jensen", email = "sam@example.com", hasPassword = true)))
        rowTitles() shouldBe
            listOf(
                "Your name",
                "Change password",
                "Turn on two-step verification",
                "Household",
                "Export lists",
                "Send crash reports",
                "Privacy policy",
                "Sign out",
                "Delete account",
                "Back",
            )
    }

    @Test
    @Config(qualifiers = "en")
    fun aGoogleAccountHasNoAddMethodOrChangeEmailRow() {
        show()
        rowTitles() shouldBe
            listOf(
                "Your name",
                "Household",
                "Export lists",
                "Send crash reports",
                "Privacy policy",
                "Sign out",
                "Delete account",
                "Back",
            )
    }

    @Test
    @Config(qualifiers = "da")
    fun danish() {
        show()
        compose.onNodeWithText("Log ud").assertExists()
        compose.onNodeWithText("Fjerner dine lister fra denne telefon").assertExists()
        compose.onNodeWithText("Privatlivspolitik").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun theDeleteAccountRowStartsTheDeletion() {
        show()
        compose
            .onNodeWithText("Delete account")
            .performScrollTo()
            .assertHasClickAction()
            .performClick()
        calls shouldBe listOf("deleteAccount")
    }

    @Test
    @Config(qualifiers = "da")
    fun theDeleteAccountRowInDanish() {
        show()
        compose.onNodeWithText("Slet konto").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun signOutWaitsWhileItRuns() {
        show(AccountUiState(profile, signingOut = true))
        compose.onNodeWithText("Sign out").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "en")
    fun signOutCallsBackAndThePrivacyLinkOpensTheEnglishText() {
        show()
        compose.onNodeWithText("Sign out").performScrollTo().performClick()
        compose.onNodeWithText("Privacy policy").performScrollTo().performClick()
        calls shouldBe listOf("signOut")
        opened shouldBe listOf("https://tally.bjarkebjarke.dk/privacy/en/")
    }

    @Test
    @Config(qualifiers = "da")
    fun thePrivacyLinkOpensTheDanishText() {
        show()
        compose.onNodeWithText("Privatlivspolitik").performScrollTo().performClick()
        opened shouldBe listOf("https://tally.bjarkebjarke.dk/privacy/da/")
    }

    /** R1-01 on #617: at 200 % on a 360x640dp phone the rows do not fit; the last one is reached by scrolling. */
    @Test
    @Config(qualifiers = "da-w360dp-h640dp-xhdpi", fontScale = 2f)
    fun atTwiceTheFontSizeThePrivacyLinkIsReachedByScrolling() {
        show(name = YourNameUiState("Sam Jensen"))
        compose
            .onNodeWithText("Privatlivspolitik")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        opened shouldBe listOf("https://tally.bjarkebjarke.dk/privacy/da/")
    }

    @Test
    @Config(qualifiers = "en")
    fun wireframe39AsksWithTheUnsentChangeText() {
        show(AccountUiState(profile, question = SignOutQuestion.NotSentYet))
        compose.onNodeWithText("Sign out?").assertExists()
        compose
            .onNodeWithText(
                "Some changes have not been sent yet. If you sign out now, they will be lost.",
            ).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Sign out anyway").performClick()
        calls shouldBe listOf("cancel", "anyway")
    }

    @Test
    @Config(qualifiers = "en")
    fun wireframe45AsksWithoutClaimingAChangeIsUnsent() {
        show(AccountUiState(profile, question = SignOutQuestion.MayNotBeSent))
        compose
            .onNodeWithText("Changes you made may not have been sent yet. If you sign out now, they may be lost.")
            .assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun theQuestionInDanish() {
        show(AccountUiState(profile, question = SignOutQuestion.NotSentYet))
        compose.onNodeWithText("Log ud?").assertExists()
        compose.onNodeWithText("Nogle ændringer er ikke sendt endnu. Hvis du logger ud nu, går de tabt.").assertExists()
        compose.onNodeWithText("Annuller").assertExists()
        compose.onNodeWithText("Log ud alligevel").assertExists()
    }

    /** M2-133: the question of an unfinished deletion says what signing out does, and offers to finish it. */
    @Test
    @Config(qualifiers = "en")
    fun anUnfinishedDeletionIsNamedAndOfferedToFinish() {
        show(AccountUiState(profile, question = SignOutQuestion.DeletionUnfinished))
        compose.onNodeWithText("Sign out?").assertExists()
        compose
            .onNodeWithText(
                "The deletion of your account is not finished. If you sign out now, your account is not deleted. " +
                    "Anything already deleted stays deleted.",
            ).assertExists()
        compose.onNodeWithText("Finish deletion").performClick()
        calls shouldBe listOf("cancel", "deleteAccount")
        calls.clear()
        compose.onNodeWithText("Sign out anyway").performClick()
        compose.onNodeWithText("Cancel").performClick()
        calls shouldBe listOf("anyway", "cancel")
    }

    @Test
    @Config(qualifiers = "da")
    fun anUnfinishedDeletionInDanish() {
        show(AccountUiState(profile, question = SignOutQuestion.DeletionUnfinished))
        compose
            .onNodeWithText(
                "Sletningen af din konto er ikke færdig. Hvis du logger ud nu, bliver din konto ikke slettet. " +
                    "Det, der allerede er slettet, forbliver slettet.",
            ).assertExists()
        compose.onNodeWithText("Gør sletningen færdig").assertExists()
        compose.onNodeWithText("Log ud alligevel").assertExists()
        compose.onNodeWithText("Annuller").assertExists()
    }

    /**
     * M2-133: finishing the deletion leads "Sign out anyway". The dialog's button flow decides which of the confirm
     * slot's buttons that is (material3 1.5.0 turned it around). Native graphics measures the text, so it can wrap.
     */
    private fun unfinishedQuestionButtons(
        finish: String,
        signOut: String,
    ): Pair<DpRect, DpRect> {
        show(AccountUiState(profile, question = SignOutQuestion.DeletionUnfinished))
        return compose.onNodeWithText(finish).getUnclippedBoundsInRoot() to
            compose.onNodeWithText(signOut).getUnclippedBoundsInRoot()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w411dp-h891dp")
    fun finishingTheDeletionLeadsSigningOutOnOneRow() {
        val (finish, signOut) = unfinishedQuestionButtons("Finish deletion", "Sign out anyway")
        finish.top shouldBe signOut.top
        (finish.left >= signOut.right) shouldBe true
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "da-w320dp-h640dp", fontScale = 2f)
    fun finishingTheDeletionLeadsSigningOutWhenTheyWrap() {
        val (finish, signOut) = unfinishedQuestionButtons("Gør sletningen færdig", "Log ud alligevel")
        (finish.bottom <= signOut.top) shouldBe true
    }

    /** M2-133: with no unfinished deletion the question offers none. */
    @Test
    @Config(qualifiers = "en")
    fun theUsualQuestionOffersNoDeletion() {
        show(AccountUiState(profile, question = SignOutQuestion.NotSentYet))
        compose.onNodeWithText("Finish deletion").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun aFailedSignOutIsAMessageReportedShownAtOnce() {
        show(AccountUiState(profile, failed = true))
        compose.onNodeWithText("Could not sign out. Try again.").assertExists()
        compose.waitForIdle()
        calls shouldBe listOf("shown")
    }

    @Test
    @Config(qualifiers = "en")
    fun backIsReported() {
        show()
        compose.onNodeWithContentDescription("Back").performClick()
        calls shouldBe listOf("back")
    }

    @Test
    @Config(qualifiers = "en")
    fun thePrivacyLinkWithNoBrowserLeavesTheScreenAsItIs() {
        noBrowser = true
        show()
        compose.onNodeWithText("Privacy policy").performScrollTo().performClick()
        compose.onNodeWithText("Privacy policy").assertExists()
        compose.onNodeWithText("Sign out").assertExists()
        opened shouldBe emptyList()
    }

    @Test
    @Config(qualifiers = "da")
    fun wireframe45InDanish() {
        show(AccountUiState(profile, question = SignOutQuestion.MayNotBeSent))
        compose
            .onNodeWithText("Ændringer, du har lavet, er måske ikke sendt endnu. Hvis du logger ud nu, kan de gå tabt.")
            .assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun aFailedSignOutInDanish() {
        show(AccountUiState(profile, failed = true))
        compose.onNodeWithText("Kunne ikke logge ud. Prøv igen.").assertExists()
    }

    @Test
    fun theAvatarLetterIsTheNameThenTheEmailInCapitals() {
        initialOf(AccountProfile("sam Jensen", "zed@example.com")) shouldBe "S"
        initialOf(AccountProfile(null, "zed@example.com")) shouldBe "Z"
        initialOf(AccountProfile("  \"Ørsted", null)) shouldBe "Ø"
        initialOf(AccountProfile("7 Eleven", null)) shouldBe "7"
        initialOf(AccountProfile(null, null)) shouldBe ""
    }

    @Test
    fun theAvatarLetterFollowsTheSavedNameAfterARename() {
        val auth = AccountProfile("Sam Jensen", "sam@example.com")
        avatarInitialOf("Zoe", auth) shouldBe "Z" // renamed: the saved name, not the sign-in's
        avatarInitialOf("  \"ørsted", auth) shouldBe "Ø"
        avatarInitialOf(null, auth) shouldBe "S" // not read yet: the Auth profile
        avatarInitialOf(null, AccountProfile(null, "zed@example.com")) shouldBe "Z"
        avatarInitialOf("Zoe", AccountProfile(null, "sam@example.com")) shouldBe "Z" // a password account
        avatarInitialOf("", auth) shouldBe "S" // a saved name without a letter falls back
        avatarInitialOf(null, AccountProfile(null, null)) shouldBe ""
    }

    @Test
    @Config(qualifiers = "en")
    fun theCrashReportsSwitchIsOffAtFirstAndSaysSo() {
        show()
        compose.onNodeWithText("Send crash reports").assertExists()
        compose.onNodeWithText("Off until you turn it on. Helps fix crashes.").assertExists()
        compose.onNodeWithText("Send crash reports").assertIsOff()
        compose.onNodeWithText("Send crash reports").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch),
        )
    }

    @Test
    @Config(qualifiers = "en")
    fun theCrashReportsSwitchShowsOnWhenTheChoiceIsOn() {
        show(AccountUiState(profile, sendCrashReports = true))
        compose.onNodeWithText("Send crash reports").assertIsOn()
    }

    @Test
    @Config(qualifiers = "en")
    fun touchingTheCrashReportsRowReportsTheNewChoice() {
        show()
        compose.onNodeWithText("Send crash reports").performClick()
        calls shouldBe listOf("crash:true")
    }

    @Test
    @Config(qualifiers = "en")
    fun touchingTheRowOfAnOnSwitchTurnsItOff() {
        show(AccountUiState(profile, sendCrashReports = true))
        compose.onNodeWithText("Off until you turn it on. Helps fix crashes.").performClick()
        calls shouldBe listOf("crash:false")
    }

    @Test
    @Config(qualifiers = "da")
    fun theCrashReportsSwitchInDanish() {
        show()
        compose.onNodeWithText("Send nedbrudsrapporter").assertExists()
        compose.onNodeWithText("Slået fra, indtil du slår det til. Hjælper med at rette nedbrud.").assertExists()
    }

    /** M1-22.3 (AUTH-11, wireframe 18): a password account has "Change password", a button that opens the screen. */
    @Test
    @Config(qualifiers = "en")
    fun aPasswordAccountHasTheChangePasswordRow() {
        show(AccountUiState(profile.copy(hasPassword = true)))
        compose
            .onNodeWithText("Change password")
            .assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()
        calls shouldBe listOf("changePassword")
    }

    @Test
    @Config(qualifiers = "da")
    fun theRowAndTheMessageInDanish() {
        show(AccountUiState(profile.copy(hasPassword = true), passwordChanged = true))
        compose.onNodeWithText("Skift adgangskode").assertHasClickAction()
        compose.onNodeWithText("Adgangskoden er skiftet").assertExists()
    }

    /** M2-49.5.5 (AUTH-09.1, wireframe 18): a password account has the entry, a button that opens enrolment. */
    @Test
    @Config(qualifiers = "en")
    fun aPasswordAccountHasTheTurnOnTwoStepRow() {
        show(AccountUiState(profile.copy(hasPassword = true)))
        compose
            .onNodeWithText("Turn on two-step verification")
            .assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()
        calls shouldBe listOf("turnOnTwoStep")
    }

    /** AUTH-09.5: a Google account is not offered the step, so the row is not there. */
    @Test
    @Config(qualifiers = "en")
    fun aGoogleAccountHasNoTurnOnTwoStepRow() {
        show(AccountUiState(profile.copy(hasPassword = false)))
        compose.onNodeWithText("Turn on two-step verification").assertDoesNotExist()
    }

    /** Wireframe 18: the Household row names the household and is a button that opens it. */
    @Test
    @Config(qualifiers = "en")
    fun theHouseholdRowNamesTheHouseholdAndOpensIt() {
        show(household = HouseholdRow.Named("Vestergade 12"))
        compose.onNodeWithText("Vestergade 12").assertExists()
        compose
            .onNodeWithText("Household")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performScrollTo()
            .performClick()
        calls shouldBe listOf("household")
    }

    /** Owner decision 7972141982 item 4: with no household the row stays, reads "None" and still opens the screen. */
    @Test
    @Config(qualifiers = "en")
    fun theHouseholdRowWithoutAHouseholdSaysNoneAndOpensTheScreen() {
        show(household = HouseholdRow.None)
        compose.onNodeWithText("None").assertExists()
        compose.onNodeWithText("Household").performScrollTo().performClick()
        calls shouldBe listOf("household")
    }

    @Test
    @Config(qualifiers = "da")
    fun theHouseholdRowWithoutAHouseholdInDanish() {
        show(household = HouseholdRow.None)
        compose.onNodeWithText("Husstand").assertExists()
        compose.onNodeWithText("Ingen").assertExists()
    }

    /** Until the household is read it is not known to be missing, so the row does not say so. */
    @Test
    @Config(qualifiers = "en")
    fun anUnreadHouseholdIsNotCalledNone() {
        show()
        compose.onNodeWithText("None").assertDoesNotExist()
        compose.onNodeWithText("Household").performScrollTo().performClick()
        calls shouldBe listOf("household")
    }

    @Test
    @Config(qualifiers = "en")
    fun theVersionLineNamesTheAppAndItsVersion() {
        show()
        compose
            .onNodeWithText("Tally 1.0")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHasNoClickAction()
    }

    /** Wireframe 18: on a screen with room to spare the version line sits at the bottom, not under the last row. */
    @Test
    @Config(qualifiers = "en-w360dp-h900dp-xhdpi")
    fun theVersionLineSitsAtTheBottomOfATallScreen() {
        show()
        val line = compose.onNodeWithText("Tally 1.0").getUnclippedBoundsInRoot()
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        (screen.bottom - line.bottom < Sizes.listRowMin) shouldBe true
    }

    @Test
    @Config(qualifiers = "da")
    fun theTwoStepRowInDanish() {
        show(AccountUiState(profile.copy(hasPassword = true)))
        compose.onNodeWithText("Slå totrinsbekræftelse til").assertHasClickAction()
    }

    /** Whether anything is drawn where the row of [title] has its leading icon. */
    private fun hasLeadingIcon(title: String): Boolean {
        val pixels =
            compose
                .onNodeWithText(title)
                .performScrollTo()
                .captureToImage()
                .toPixelMap()
        val left = with(compose.density) { Sizes.screenGutter.roundToPx() }
        val columns = left until left + with(compose.density) { Sizes.icon.roundToPx() }
        return columns.any { x -> (0 until pixels.height).any { y -> pixels[x, y] != pixels[0, 0] } }
    }

    /** Owner decision 7972141982 item 3. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "en-w360dp-h900dp-xhdpi")
    fun exportAndPrivacyHaveALeadingIconLikeTheOtherRows() {
        show()
        listOf("Household", "Sign out", "Export lists", "Privacy policy").map(::hasLeadingIcon) shouldBe
            List(4) { true }
    }

    /** The text each line of [title] starts with, to the end of the title. */
    private fun lineStarts(title: String): List<String> {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithText(title, useUnmergedTree = true).fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        return (0 until layout.lineCount).map { title.substring(layout.getLineStart(it)) }
    }

    /** R1-01: a long Danish word at twice the font size breaks between its parts, not anywhere. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "da-w360dp-h640dp-xhdpi", fontScale = 2f)
    fun theCrashTitleBreaksBetweenItsPartsAtTwiceTheFontSize() {
        show()
        lineStarts("Send nedbrudsrapporter") shouldContain "rapporter"
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "da-w320dp-h640dp-xhdpi", fontScale = 2f)
    fun theTwoStepTitleBreaksBetweenItsPartsOnASmallPhone() {
        show(AccountUiState(profile.copy(hasPassword = true)))
        lineStarts("Slå totrinsbekræftelse til") shouldContain "bekræftelse til"
    }
}
