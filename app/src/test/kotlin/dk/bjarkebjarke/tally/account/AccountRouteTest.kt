package dk.bjarkebjarke.tally.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCrashReports
import dk.bjarkebjarke.tally.testing.FakeDeletionMarker
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-133

/** M1-202: the route reads the signed-in account at every opening, because its view model outlives a sign-out. */
@RunWith(RobolectricTestRunner::class)
class AccountRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val sam = AccountProfile("Sam Jensen", "sam@example.com")
    private val alex = AccountProfile("Alex Holm", "alex@example.com")
    private val profiles = FakeAccountProfiles(sam)
    private val connectivity = FakeConnectivity()
    private val marker = FakeDeletionMarker()
    private val account =
        AccountViewModel(
            profiles,
            FakeCrashReports(),
            SignOut(
                connectivity,
                FakeLocalUserData(),
                FakeAuthentication(),
                FakeGoogleCredentials(),
                CoroutineScope(SupervisorJob()),
            ),
            idleDeleteAccount(connectivity, marker = marker),
            FakeSessionState(),
        )
    private val yourName = YourNameViewModel(FakeProfileRepository(), connectivity, SavedStateHandle())
    private val deleteAccount = idleDeleteAccountViewModel(connectivity)
    private var shown by mutableStateOf(true)

    @Test
    fun eachOpeningReadsTheAccountSignedInNow() {
        compose.setContent {
            TallyTheme(
                false,
            ) {
                if (shown) {
                    AccountRoute(
                        account,
                        yourName,
                        deleteAccount,
                        idleExportViewModel(connectivity),
                        {},
                        {},
                        {},
                        {},
                        {},
                    )
                }
            }
        }
        profiles.profile = alex
        shown = false
        compose.waitForIdle()
        account.uiState.value.profile shouldBe sam
        shown = true
        compose.waitForIdle()
        account.uiState.value.profile shouldBe alex
    }

    /** M1-32.6 (R1-01): the Delete account row starts the check, which the idle server answers with the confirm. */
    @Test
    fun theDeleteAccountRowStartsTheCheck() {
        compose.setContent {
            TallyTheme(
                false,
            ) { AccountRoute(account, yourName, deleteAccount, idleExportViewModel(connectivity), {}, {}, {}, {}, {}) }
        }
        deleteAccount.uiState.value.step shouldBe DeleteAccountStep.None
        compose.onNodeWithText("Delete account").performScrollTo().performClick()
        compose.waitForIdle()
        deleteAccount.uiState.value.step shouldBe DeleteAccountStep.Confirm
    }

    /** M2-133: "Finish deletion" in the sign-out question closes it and starts the Delete account check. */
    @Test
    @Config(qualifiers = "en")
    fun finishingAnUnfinishedDeletionFromTheSignOutQuestionStartsTheCheck() {
        marker.saved = "me"
        compose.setContent {
            TallyTheme(
                false,
            ) { AccountRoute(account, yourName, deleteAccount, idleExportViewModel(connectivity), {}, {}, {}, {}, {}) }
        }
        compose.onNodeWithText("Sign out").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Finish deletion").performClick()
        compose.waitForIdle()
        account.uiState.value.question shouldBe null
        deleteAccount.uiState.value.step shouldBe DeleteAccountStep.Confirm
        marker.saved shouldBe "me"
    }

    /** M2-133: offline the deletion cannot go on: the check says so, and the deletion stays unfinished. */
    @Test
    @Config(qualifiers = "en")
    fun finishingAnUnfinishedDeletionOfflineSaysItNeedsAConnection() {
        marker.saved = "me"
        connectivity.online = false
        compose.setContent {
            TallyTheme(
                false,
            ) { AccountRoute(account, yourName, deleteAccount, idleExportViewModel(connectivity), {}, {}, {}, {}, {}) }
        }
        compose.onNodeWithText("Sign out").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Finish deletion").performClick()
        compose.waitForIdle()
        deleteAccount.uiState.value.error shouldBe DeleteAccountError.NeedsConnection
        marker.saved shouldBe "me"
    }

    /** M1-32.6.2: the route draws the dialog of the view model's step, and its Cancel empties it. */
    @Test
    fun theRouteShowsTheConfirmDialogAndCancelClosesIt() {
        compose.setContent {
            TallyTheme(
                false,
            ) { AccountRoute(account, yourName, deleteAccount, idleExportViewModel(connectivity), {}, {}, {}, {}, {}) }
        }
        compose.onNodeWithText("Delete account").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Delete your account?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Delete your account?").assertDoesNotExist()
        deleteAccount.uiState.value.step shouldBe DeleteAccountStep.None
    }

    /** M1-32.6.2 (R1-01, wireframe 38): Go to household closes the dialog and opens the household screen, once. */
    @Test
    fun goToHouseholdClosesTheDialogAndOpensTheHousehold() {
        val transfer = idleDeleteAccountViewModel(connectivity, ownerWithMembers = true)
        var opened = 0
        compose.setContent {
            TallyTheme(false) {
                AccountRoute(
                    account,
                    yourName,
                    transfer,
                    idleExportViewModel(connectivity),
                    {},
                    {},
                    {},
                    { opened++ },
                    {},
                )
            }
        }
        compose.onNodeWithText("Delete account").performScrollTo().performClick()
        compose.waitForIdle()
        transfer.uiState.value.step shouldBe DeleteAccountStep.TransferFirst
        compose.onNodeWithText("Go to household").performClick()
        compose.waitForIdle()
        opened shouldBe 1
        transfer.uiState.value.step shouldBe DeleteAccountStep.None
    }
}
