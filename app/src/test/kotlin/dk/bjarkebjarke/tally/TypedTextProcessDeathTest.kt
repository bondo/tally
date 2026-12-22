package dk.bjarkebjarke.tally

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.account.NameEdit
import dk.bjarkebjarke.tally.account.YourNameViewModel
import dk.bjarkebjarke.tally.domain.account.Renaming
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.household.HouseholdViewModel
import dk.bjarkebjarke.tally.household.JoinProgress
import dk.bjarkebjarke.tally.openlist.RenameDraft
import dk.bjarkebjarke.tally.openlist.RenameListViewModel
import dk.bjarkebjarke.tally.signin.EmailSignInViewModel
import dk.bjarkebjarke.tally.signin.ResetPasswordViewModel
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.testing.NothingToClear
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
    private val membership = FakeCurrentMembership()
    private val households = FakeHouseholds(membership)
    private val lists =
        FakeLists("sam").apply {
            seed(TallyList("l1", ListKind.PLAIN, "Games", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0))
        }

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun account() = PasswordAccount(connectivity, authentication, NothingToClear) { 0L }

    private fun signIn() = EmailSignInViewModel(account(), session, handle)

    private fun reset() = ResetPasswordViewModel(account(), session, handle)

    private fun yourName() = YourNameViewModel(profiles, connectivity, handle)

    private fun rename() = RenameListViewModel(lists, session, handle)

    private fun household() =
        HouseholdViewModel(membership, households, FakeHouseholdDetails(), connectivity, JoinProgress(), handle)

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

    @Test
    fun aFinishedSignInEmptiesTheKeptEmail() {
        signIn().apply {
            emailChanged("sam@example.com")
            passwordChanged("hunter2")
            signIn()
        }
        kept() shouldBe emptyList<Any>()
        signIn().uiState.value.email shouldBe ""
    }

    @Test
    fun signingInAnotherWayEmptiesTheSignInAndResetForms() {
        val signIn = signIn().apply { emailChanged("sam@example.com") }
        session.signedIn = true
        signIn.uiState.value.email shouldBe ""
        kept() shouldBe emptyList<Any>()

        session.signedIn = false
        val reset = reset().apply { emailChanged("kim@example.com") }
        session.signedIn = true
        reset.uiState.value.email shouldBe ""
        kept() shouldBe emptyList<Any>()
    }

    @Test
    fun theResetEmailComesBack() {
        reset().emailChanged("sam@example.com")
        reset().uiState.value.email shouldBe "sam@example.com"
    }

    @Test
    fun aSentResetLinkEmptiesTheKeptEmailAndAFailedOneKeepsIt() {
        authentication.resetAnswer = PasswordAnswer.TooManyAttempts
        val viewModel = reset().apply { emailChanged("sam@example.com") }
        viewModel.sendLink()
        kept() shouldBe listOf("sam@example.com")

        authentication.resetAnswer = PasswordAnswer.Done
        viewModel.sendLink()
        kept() shouldBe emptyList<Any>()
        viewModel.uiState.value.email shouldBe "sam@example.com"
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

    @Test
    fun theNewHouseholdNameComesBack() {
        household().nameChanged("Vestergade 12")
        household().uiState.value.newName shouldBe "Vestergade 12"
    }

    @Test
    fun aNewHouseholdNameIsNotShownToAnotherAccount() {
        household().nameChanged("Vestergade 12")
        membership.user = CurrentUser("kim", null)
        household().uiState.value.newName shouldBe ""
        kept() shouldBe emptyList<Any>()
    }

    @Test
    fun aCreatedHouseholdEmptiesTheKeptName() {
        val viewModel = household().apply { nameChanged("Vestergade 12") }
        viewModel.create()
        viewModel.uiState.value.newName shouldBe ""
        kept() shouldBe emptyList<Any>()
    }

    @Test
    fun signingOutEmptiesTheNewHouseholdName() {
        val viewModel = household().apply { nameChanged("Vestergade 12") }
        membership.user = null
        viewModel.uiState.value.newName shouldBe ""
        kept() shouldBe emptyList<Any>()
        membership.user = CurrentUser("kim", null)
        viewModel.uiState.value.newName shouldBe ""
    }
}
