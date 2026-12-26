package dk.bjarkebjarke.tally

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.account.ChangePasswordViewModel
import dk.bjarkebjarke.tally.account.DeleteAccountViewModel
import dk.bjarkebjarke.tally.account.NameEdit
import dk.bjarkebjarke.tally.account.YourNameViewModel
import dk.bjarkebjarke.tally.domain.account.Renaming
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.openlist.RenameDraft
import dk.bjarkebjarke.tally.openlist.RenameListViewModel
import dk.bjarkebjarke.tally.secondfactor.SecondFactorViewModel
import dk.bjarkebjarke.tally.signin.CreateAccountViewModel
import dk.bjarkebjarke.tally.signin.EmailSignInUiState
import dk.bjarkebjarke.tally.signin.EmailSignInViewModel
import dk.bjarkebjarke.tally.signin.ResetPasswordUiState
import dk.bjarkebjarke.tally.signin.ResetPasswordViewModel
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.NothingToClear
import dk.bjarkebjarke.tally.totp.TotpEnrolViewModel
import dk.bjarkebjarke.tally.totp.TotpTurnOffViewModel
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-141

/**
 * M2-141 (#866): what is typed comes back after process death, which a new view model on the same [SavedStateHandle]
 * stands for. A password never does, and signing out or finishing the form empties what was kept.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TypedTextProcessDeathTest {
    private val handle = SavedStateHandle()
    private val session = FakeSessionState(signedIn = false)
    private val connectivity = FakeConnectivity()
    private val authentication = FakePasswordAuthentication()
    private val profiles = FakeProfileRepository().apply { name.value = "Sam Jensen" }
    private val lists =
        FakeLists("sam").apply {
            seed(TallyList("l1", ListKind.PLAIN, "Games", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0))
        }

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    private val screen = CoroutineScope(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() {
        screen.cancel()
        Dispatchers.resetMain()
    }

    private fun account() = PasswordAccount(connectivity, authentication, NothingToClear) { 0L }

    private fun signIn() = EmailSignInViewModel(account(), session, handle)

    private fun reset() = ResetPasswordViewModel(account(), session, handle)

    /** Its state is collected, as the root does. */
    private fun yourName() =
        YourNameViewModel(profiles, connectivity, handle).also { screen.launch { it.uiState.collect {} } }

    private fun rename() = RenameListViewModel(lists, session, handle)

    private fun kept() = handle.keys().mapNotNull { handle.get<Any?>(it) }

    @Test
    fun theSignInEmailComesBackAndThePasswordDoesNot() {
        signIn().apply {
            emailChanged("sam@example.com")
            passwordChanged("hunter2")
            togglePasswordVisible()
        }
        val restored = signIn().uiState.value
        restored.email shouldBe "sam@example.com"
        restored.password shouldBe ""
        restored.passwordVisible shouldBe false
        kept() shouldBe listOf("sam@example.com")
    }

    @Test
    fun aRefusedSignInKeepsTheEmail() {
        authentication.signInAnswer = PasswordAnswer.Refused
        signIn().apply {
            emailChanged("sam@example.com")
            passwordChanged("wrong")
            signIn()
        }
        kept() shouldBe listOf("sam@example.com")
    }

    // trace: M2-314 AUTH-09.3
    @Test
    fun aSignInThatWaitsForItsCodeKeepsTheEmailAndNeverThePassword() {
        authentication.signInAnswer = PasswordAnswer.SecondFactorRequired
        signIn().apply {
            emailChanged("sam@example.com")
            passwordChanged("hunter2")
            signIn()
        }
        kept() shouldBe listOf("sam@example.com")
        val restored = signIn().uiState.value
        restored.email shouldBe "sam@example.com"
        restored.password shouldBe ""
    }

    @Test
    fun aFinishedSignInEmptiesTheKeptEmail() {
        signIn().apply {
            emailChanged("sam@example.com")
            passwordChanged("hunter2")
            signIn()
        }
        session.signedIn = true
        kept() shouldBe emptyList<Any>()
        signIn().uiState.value.email shouldBe ""
    }

    @Test
    fun signingInAnotherWayEmptiesTheSignInAndResetForms() {
        val signIn = signIn().apply { emailChanged("sam@example.com") }
        session.signedIn = true
        kept() shouldBe emptyList<Any>()
        session.signedIn = false
        signIn.uiState.value.email shouldBe ""

        val reset = reset().apply { emailChanged("kim@example.com") }
        session.signedIn = true
        reset.uiState.value.email shouldBe ""
        kept() shouldBe emptyList<Any>()
    }

    @Test
    fun signingInAnotherWayAlsoDropsTheSignInError() {
        authentication.signInAnswer = PasswordAnswer.Refused
        val viewModel =
            signIn().apply {
                emailChanged("sam@example.com")
                signIn()
            }
        session.signedIn = true
        session.signedIn = false
        viewModel.uiState.value shouldBe EmailSignInUiState()
    }

    // trace: M2-367 AUTH-07.5

    /** Only the button is off while a signed-in form waits to be left: what is typed then is not saved. */
    @Test
    fun whatIsTypedInASignedInFormIsNotSaved() {
        val signIn = signIn()
        val create = CreateAccountViewModel(account(), FakeProfileRepository(mutableListOf()), session, handle)
        session.signedIn = true
        signIn.emailChanged("sam@example.com")
        create.emailChanged("sam@example.com")
        create.nameChanged("Sam")
        kept() shouldBe emptyList<Any>()
    }

    // trace: M2-367.1 AUTH-07.5
    @Test
    fun anEmailCarriedToResetWhileSignedInIsNotSaved() {
        val reset = reset()
        session.signedIn = true
        reset.carried("sam@example.com")
        reset.sendLink()
        reset.uiState.value.sent shouldBe true
        kept() shouldBe emptyList<Any>()
        session.signedIn = false
        reset.uiState.value shouldBe ResetPasswordUiState()
    }

    /** Codes, the authenticator secret and the other passwords: their view models have nowhere to keep them. */
    @Test
    fun theViewModelsWithCodesSecretsOrPasswordsTakeNoSavedState() {
        listOf(
            SecondFactorViewModel::class,
            TotpEnrolViewModel::class,
            TotpTurnOffViewModel::class,
            ChangePasswordViewModel::class,
            DeleteAccountViewModel::class,
        ).flatMap { model -> model.java.constructors.flatMap { it.parameterTypes.toList() } }
            .contains(SavedStateHandle::class.java) shouldBe false
    }

    @Test
    fun theResetEmailComesBack() {
        reset().emailChanged("sam@example.com")
        reset().uiState.value.email shouldBe "sam@example.com"
    }

    @Test
    fun aSentResetLinkComesBackWithItsAddressUntilSignInAndAFailedOneWithoutTheMessage() {
        authentication.resetAnswer = PasswordAnswer.TooManyAttempts
        val viewModel = reset().apply { emailChanged("sam@example.com") }
        viewModel.sendLink()
        reset().uiState.value shouldBe ResetPasswordUiState(email = "sam@example.com")

        authentication.resetAnswer = PasswordAnswer.Done
        viewModel.sendLink()
        reset().uiState.value shouldBe ResetPasswordUiState(email = "sam@example.com", sent = true)

        viewModel.emailChanged("kim@example.com")
        reset().uiState.value shouldBe ResetPasswordUiState(email = "kim@example.com")

        viewModel.sendLink()
        session.signedIn = true
        kept() shouldBe emptyList<Any>()
    }

    @Test
    fun theTypedNameComesBackInItsOpenDialog() {
        yourName().apply {
            edit()
            nameChanged("Sammy")
        }
        yourName().uiState.value.editing shouldBe NameEdit("Sammy")
    }

    @Test
    fun aClosedNameDialogStaysClosed() {
        yourName().apply {
            edit()
            nameChanged("Sammy")
            cancel()
        }
        yourName().uiState.value.editing shouldBe null
        kept() shouldBe emptyList<Any>()
    }

    @Test
    fun aSavedNameEmptiesTheKeptTextAndAFailedSaveKeepsIt() {
        profiles.renaming = Renaming.Failed
        val viewModel =
            yourName().apply {
                edit()
                nameChanged("Sammy")
                save()
            }
        kept() shouldBe listOf("Sammy")

        profiles.renameSaves = true
        profiles.renaming = Renaming.Renamed
        viewModel.save()
        kept() shouldBe emptyList<Any>()
    }

    @Test
    fun signingOutEmptiesTheKeptName() {
        val viewModel =
            yourName().apply {
                edit()
                nameChanged("Sammy")
            }
        profiles.name.value = null
        viewModel.uiState.value.editing shouldBe null
        kept() shouldBe emptyList<Any>()
    }

    @Test
    fun theListRenameDraftComesBackForItsListOnly() {
        session.signedIn = true
        rename().apply {
            open("l1", "Games")
            nameChanged("Board games")
        }
        val restored = rename()
        restored.uiState.value shouldBe RenameDraft("Board games", null)
        restored.isFor("l1") shouldBe true
        restored.isFor("l2") shouldBe false
        restored.open("l1", "Games")
        restored.uiState.value shouldBe RenameDraft("Board games", null)
    }

    @Test
    fun cancelOrARenameEmptiesTheKeptDraft() {
        session.signedIn = true
        rename().apply {
            open("l1", "Games")
            cancel()
        }
        rename().uiState.value shouldBe null
        kept() shouldBe emptyList<Any>()

        rename().apply {
            open("l1", "Games")
            nameChanged("Board games")
            rename()
        }
        rename().uiState.value shouldBe null
        kept() shouldBe emptyList<Any>()
    }

    @Test
    fun signingOutEmptiesTheListRenameDraft() {
        session.signedIn = true
        val viewModel =
            rename().apply {
                open("l1", "Games")
                nameChanged("Secret plans")
            }
        session.signedIn = false
        viewModel.uiState.value shouldBe null
        kept() shouldBe emptyList<Any>()
    }
}
