package dk.bjarkebjarke.tally.start

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import dk.bjarkebjarke.tally.ApplicationScope
import dk.bjarkebjarke.tally.FirebaseRule
import dk.bjarkebjarke.tally.MainActivity
import dk.bjarkebjarke.tally.PENDING_INVITE_LINK
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.SPLASH_CEILING_MS
import dk.bjarkebjarke.tally.TOTP_KEY_GIVEN_TO
import dk.bjarkebjarke.tally.account.DeleteAccountModule
import dk.bjarkebjarke.tally.account.IdleServer
import dk.bjarkebjarke.tally.account.idleDeleteAccount
import dk.bjarkebjarke.tally.connectivity.ConnectivityModule
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeletionAnswer
import dk.bjarkebjarke.tally.domain.account.DeletionMarker
import dk.bjarkebjarke.tally.domain.account.NameSaving
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import dk.bjarkebjarke.tally.domain.household.InviteLink
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.list.Wanted
import dk.bjarkebjarke.tally.domain.session.Authentication
import dk.bjarkebjarke.tally.domain.session.GoogleCredentials
import dk.bjarkebjarke.tally.domain.session.GoogleSignIn
import dk.bjarkebjarke.tally.domain.session.GoogleSignInResult
import dk.bjarkebjarke.tally.domain.session.LocalUserData
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.domain.session.PasswordAuthentication
import dk.bjarkebjarke.tally.domain.session.SecondFactorResolver
import dk.bjarkebjarke.tally.domain.session.SessionNote
import dk.bjarkebjarke.tally.domain.session.SessionNoteStore
import dk.bjarkebjarke.tally.domain.session.SessionState
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.start.EmailVerification
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import dk.bjarkebjarke.tally.domain.start.NameState
import dk.bjarkebjarke.tally.domain.start.UpdateGate
import dk.bjarkebjarke.tally.drawnText
import dk.bjarkebjarke.tally.join.PendingInvite
import dk.bjarkebjarke.tally.openlist.RenameListViewModel
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_CODE_TAG
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_TITLE_TAG
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_VERIFY_TAG
import dk.bjarkebjarke.tally.session.SessionModule
import dk.bjarkebjarke.tally.session.StartedActivity
import dk.bjarkebjarke.tally.signin.CREATE_ACCOUNT_BUTTON_TAG
import dk.bjarkebjarke.tally.signin.CREATE_ACCOUNT_EMAIL_TAG
import dk.bjarkebjarke.tally.signin.CREATE_ACCOUNT_NAME_TAG
import dk.bjarkebjarke.tally.signin.CREATE_ACCOUNT_PASSWORD_TAG
import dk.bjarkebjarke.tally.signin.CreateAccountUiState
import dk.bjarkebjarke.tally.signin.CreateAccountViewModel
import dk.bjarkebjarke.tally.signin.EMAIL_FIELD_TAG
import dk.bjarkebjarke.tally.signin.EmailSignInUiState
import dk.bjarkebjarke.tally.signin.EmailSignInViewModel
import dk.bjarkebjarke.tally.signin.PASSWORD_FIELD_TAG
import dk.bjarkebjarke.tally.signin.ResetPasswordUiState
import dk.bjarkebjarke.tally.signin.ResetPasswordViewModel
import dk.bjarkebjarke.tally.signin.SIGN_IN_BUTTON_TAG
import dk.bjarkebjarke.tally.signin.SignInUiState
import dk.bjarkebjarke.tally.signin.SignInViewModel
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeDeletionMarker
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import dk.bjarkebjarke.tally.testing.FakeSecondFactorResolver
import dk.bjarkebjarke.tally.testing.FakeSessionState
import dk.bjarkebjarke.tally.totp.TotpKeyNote
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Collections
import javax.inject.Inject

// trace: M1-60 AUTH-01.1
// trace: M2-45

/**
 * M1-60: the real activity, its Hilt ViewModel and the root, with a signed-out session, open on sign-in. Fakes replace
 * the Firebase session module and the gates (M1-88, M1-89), so the test needs no Firebase app.
 */
@HiltAndroidTest
@UninstallModules(SessionModule::class, GateModule::class, ConnectivityModule::class, DeleteAccountModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class SignedOutStartTest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    /**
     * The activity's household sources ask for FirebaseAuth, so the default FirebaseApp must exist before it starts;
     * without this the class passed only after another one had initialised it.
     */
    @get:Rule(order = 1)
    val firebase = FirebaseRule()

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    private val fakeConnectivity = FakeConnectivity(online = true)

    @BindValue
    @JvmField
    val session: SessionState = FakeSessionState(signedIn = false)

    @BindValue
    @JvmField
    val connectivity: Connectivity = fakeConnectivity

    @BindValue
    @JvmField
    val connectivityUpdates: ConnectivityUpdates = fakeConnectivity

    @BindValue
    @JvmField
    val credentials: GoogleCredentials = FakeGoogleCredentials()

    private val fakePasswords = FakePasswordAuthentication()

    /** The email sign-in screen's view model (M1-134) needs the password calls bound. */
    @BindValue
    @JvmField
    val passwordAuthentication: PasswordAuthentication = fakePasswords

    @BindValue
    @JvmField
    val secondFactorResolver: SecondFactorResolver = FakeSecondFactorResolver()

    private val fakeAuthentication = FakeAuthentication()

    @BindValue
    @JvmField
    val authentication: Authentication = fakeAuthentication

    /**
     * The update gate answers from the stored minimum at once (M2-45) and reads config/app (M1-82) until the test lets
     * that read end.
     */
    private val gateAnswers = CompletableDeferred<Unit>()

    /** The stored minimum, read at once unless a test holds it back to keep the start Loading (M2-47). */
    private var storedMinimum = CompletableDeferred(Unit)

    @BindValue
    @JvmField
    val update: UpdateGate =
        UpdateGate {
            flow {
                storedMinimum.await()
                emit(false)
                gateAnswers.await()
            }
        }

    @BindValue
    @JvmField
    val email: EmailVerification = FakeEmailVerification()

    /** The name gate's answer, given at once unless a test holds it back, as a slow server does (M2-367). */
    private var nameRead = CompletableDeferred(true)

    /** Create account's name write, done at once unless a test holds it back. */
    private var nameWrite = CompletableDeferred(Unit)

    @BindValue
    @JvmField
    val name: NameState =
        NameState {
            flow { emit(nameRead.await()) }
        }

    /** The create-account screen's view model (M1-136) saves the name through it. */
    @BindValue
    @JvmField
    val profiles: ProfileRepository =
        object : ProfileRepository by FakeProfileRepository() {
            override suspend fun saveName(name: String) = nameWrite.await().let { NameSaving.Queued }
        }

    @BindValue
    @JvmField
    val notices: HouseholdNotices = FakeHouseholdNotices()

    /**
     * The household sources (M1-19.3, HouseholdModule) hang on the app's one Firestore holder, which SessionModule
     * gave. Signed out, nothing reaches it (its Firestore is made on first use): the household view model is never
     * built.
     */
    @BindValue
    @JvmField
    val firestoreSession: FirestoreSession = FirestoreSession()

    /** What the signed-out cleanup (M1-89) deletes; it runs on a thread of the application scope. */
    private val steps: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** The Account screen's profile (M1-25). */
    @BindValue
    @JvmField
    val accountProfiles: AccountProfiles = FakeAccountProfiles()

    private val marker = FakeDeletionMarker() // empty: a test saves one before it launches its own activity

    /** DeleteAccountModule's, which the signed-out cleanup asks (M2-374). */
    @BindValue
    @JvmField
    val deletionMarker: DeletionMarker = marker

    @BindValue
    @JvmField
    val deleteAccount: DeleteAccount =
        idleDeleteAccount(
            answers = IdleServer(authAnswer = DeletionAnswer.RecentSignInRequired),
            marker = marker,
            reauthAnswer = PasswordAnswer.SecondFactorRequired,
        )

    @BindValue
    @JvmField
    val userData: LocalUserData = FakeLocalUserData(steps = steps)

    @Inject
    lateinit var googleSignIn: GoogleSignIn

    @Inject
    lateinit var pendingInvite: PendingInvite

    @Inject
    lateinit var sessionNotes: SessionNoteStore

    @Inject
    lateinit var queued: QueuedRecord

    @Inject
    lateinit var startedActivity: StartedActivity

    @Inject
    lateinit var totpKeyNote: TotpKeyNote

    @Inject
    @ApplicationScope
    lateinit var applicationScope: CoroutineScope

    @Test
    fun signedOutStartShowsSignIn() {
        gateAnswers.complete(Unit)
        compose.waitUntil(START_TIMEOUT_MS) {
            compose.onAllNodesWithText(compose.activity.getString(R.string.app_tag)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(compose.activity.getString(R.string.app_tag)).assertExists()
        compose.onNodeWithText(compose.activity.getString(R.string.lists_empty_title)).assertDoesNotExist()
    }

    // trace: M2-47

    /** M2-47: the real activity keeps the system splash while the start is Loading, and drops it on the first step. */
    @Test
    fun theSplashStaysOverTheLoadingStartOfTheRealActivity() {
        storedMinimum = CompletableDeferred()
        val started = SystemClock.uptimeMillis()
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val content = controller.get().findViewById<View>(android.R.id.content)
            content.viewTreeObserver.dispatchOnPreDraw() shouldBe true
            storedMinimum.complete(Unit)
            compose.waitUntil(START_TIMEOUT_MS) { !content.viewTreeObserver.dispatchOnPreDraw() }
            // released by the Ready state, not by the ceiling
            (SystemClock.uptimeMillis() - started) shouldBeLessThan SPLASH_CEILING_MS
        }
    }

    /** M1-139: "Use email and password" opens the email screen in the real activity, and its Back returns. */
    @Test
    fun theEmailButtonOpensTheEmailScreenAndBackReturns() {
        openEmailScreen()
        compose.onNodeWithText(compose.activity.getString(R.string.auth_password)).assertExists()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.account_back)).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.signin_email)).assertExists()
    }

    /** R1-03: the email screen's "Create account" link opens screen 26 in the real activity, and Back returns. */
    @Test
    fun theCreateAccountLinkOpensScreen26AndBackReturns() {
        openEmailScreen()
        compose.onNodeWithText(compose.activity.getString(R.string.email_signin_create)).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.create_account_name)).assertExists()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.account_back)).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.auth_password)).assertExists()
    }

    /**
     * M2-141: the view models that empty kept text are built while the sign-in flow shows, not only with their own
     * screen, so text a process death left is seen by a sign-in or a sign-out.
     *
     * trace: M2-141
     */
    @Test
    fun theViewModelsThatEmptyKeptTextAreBuiltWithTheSignInFlow() {
        gateAnswers.complete(Unit)
        val useEmail = compose.activity.getString(R.string.signin_email)
        compose.waitUntil(START_TIMEOUT_MS) { compose.onAllNodesWithText(useEmail).fetchSemanticsNodes().isNotEmpty() }
        val built = compose.activity.viewModelStore.keys()
        for (model in listOf(ResetPasswordViewModel::class, RenameListViewModel::class)) {
            built.any { it.endsWith(model.java.canonicalName!!) } shouldBe true
        }
    }

    /**
     * M1-16: the graph's GoogleSignIn reaches the fake picker and Firebase. The button is off in v1 (M1-86), so the
     * step is called directly; the button's own wiring is SignInScreenTest's.
     */
    @Test
    fun googleSignInRunsThroughTheGraph() {
        hilt.inject()
        runBlocking { googleSignIn() }
        fakeAuthentication.googleIdTokens shouldBe listOf("fake-google-id-token")
    }

    // trace: M2-134 AUTH-09.3

    /** M2-134: the real activity shows the code screen after Google, and its Back returns to sign-in. */
    @Test
    fun aGoogleSignInThatNeedsACodeShowsTheCodeScreenAndBackReturns() {
        fakeAuthentication.googleResult = GoogleSignInResult.SecondFactorNeeded
        continueWithGoogle()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertExists()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.account_back)).performClick()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(R.string.signin_google)).assertExists()
    }

    /** M2-134 (AUTH-09.3): a wrong code after Google is the field error, as after a password. */
    @Test
    fun aWrongCodeAfterAGoogleSignInStaysOnTheCodeScreen() {
        fakeAuthentication.googleResult = GoogleSignInResult.SecondFactorNeeded
        (secondFactorResolver as FakeSecondFactorResolver).answer = TotpAnswer.WrongCode
        continueWithGoogle()
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput("482193")
        compose.onNodeWithTag(SECOND_FACTOR_VERIFY_TAG).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.second_factor_code_wrong)).assertExists()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertExists()
    }

    /** A check still running when Back was pressed must neither leave the next code step busy nor answer it. */
    @Test
    fun aNewCodeStepDropsTheCheckThatStillRanWhenTheLastOneWasLeft() {
        fakeAuthentication.googleResult = GoogleSignInResult.SecondFactorNeeded
        val resolver = secondFactorResolver as FakeSecondFactorResolver
        val gate = CompletableDeferred<Unit>()
        resolver.gate = gate
        continueWithGoogle()
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput("482193")
        compose.onNodeWithTag(SECOND_FACTOR_VERIFY_TAG).performClick()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.account_back)).performClick()
        continueWithGoogle()
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput("111111")
        compose.onNodeWithTag(SECOND_FACTOR_VERIFY_TAG).assertIsEnabled()
    }

    @Test
    fun aFailedGoogleSignInShowsNoCodeScreen() {
        fakeAuthentication.googleResult = GoogleSignInResult.Failed
        continueWithGoogle()
        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
    }

    @Test
    fun aNewCodeStepAtTheStartsFinishDropsTheCheckThatStillRan() {
        (secondFactorResolver as FakeSecondFactorResolver).gate = CompletableDeferred()
        val strings = compose.activity
        compose.activityRule.scenario.close()
        (session as FakeSessionState).signedIn = true // a deletion is finished for a signed-in user only (M2-180.7)
        marker.saved = "me"
        gateAnswers.complete(Unit)
        ActivityScenario.launch(MainActivity::class.java).use {
            fun codeAfterConfirm(code: String) {
                compose.onNodeWithText(strings.getString(R.string.account_delete)).performClick()
                compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput(code)
            }
            codeAfterConfirm("482193")
            compose.onNodeWithTag(SECOND_FACTOR_VERIFY_TAG).performClick()
            compose.onNodeWithContentDescription(strings.getString(R.string.account_back)).performClick()
            codeAfterConfirm("111111")
            compose.onNodeWithTag(SECOND_FACTOR_VERIFY_TAG).assertIsEnabled()
        }
    }

    // trace: M2-314 AUTH-09.3

    /**
     * M2-314: Firebase keeps the waiting sign-in only in memory, so after a process death the code step is brought back
     * with nothing to answer it. The email form says so and keeps the email, never the password; the message goes with
     * the next visit.
     */
    @Test
    fun aCodeStepWithNothingWaitingSendsAPasswordSignInBackWithTheEmailAndAMessage() {
        fakePasswords.signInAnswer = PasswordAnswer.SecondFactorRequired
        (secondFactorResolver as FakeSecondFactorResolver).answer = TotpAnswer.NotSignedIn
        openEmailScreen()
        signInByEmail()
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput("482193")
        compose.onNodeWithTag(SECOND_FACTOR_VERIFY_TAG).performClick()

        compose.onNodeWithTag(SECOND_FACTOR_TITLE_TAG).assertDoesNotExist()
        compose.onNodeWithText(CODE_STEP_ENDED).assertExists()
        compose.onNodeWithTag(EMAIL_FIELD_TAG).assert(hasText("sam@example.com"))
        compose.onNodeWithText("hunter2").assertDoesNotExist()
        compose.onNodeWithText("•••••••").assertDoesNotExist()

        compose.onNodeWithContentDescription(compose.activity.getString(R.string.account_back)).performClick()
        openEmailScreen()
        compose.onNodeWithText(CODE_STEP_ENDED).assertDoesNotExist()
    }

    // trace: M2-314 AUTH-09.3

    /** M2-314: the same after Google, on the sign-in screen, until the email screen is opened. */
    @Test
    fun aCodeStepWithNothingWaitingSendsAGoogleSignInBackWithAMessage() {
        fakeAuthentication.googleResult = GoogleSignInResult.SecondFactorNeeded
        (secondFactorResolver as FakeSecondFactorResolver).answer = TotpAnswer.NotSignedIn
        continueWithGoogle()
        compose.onNodeWithTag(SECOND_FACTOR_CODE_TAG).performTextInput("482193")
        compose.onNodeWithTag(SECOND_FACTOR_VERIFY_TAG).performClick()

        compose.onNodeWithText(compose.activity.getString(R.string.signin_google)).assertExists()
        compose.onNodeWithText(CODE_STEP_ENDED).assertExists()

        compose.onNodeWithText(compose.activity.getString(R.string.signin_email)).performClick()
        compose.onNodeWithText(CODE_STEP_ENDED).assertDoesNotExist()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.account_back)).performClick()
        compose.onNodeWithText(CODE_STEP_ENDED).assertDoesNotExist()
    }

    // trace: M2-314 AUTH-09.3

    /** M2-314: leaving the code step with Back is the user's own choice: no message. */
    @Test
    fun leavingTheCodeStepWithBackShowsNoMessage() {
        fakeAuthentication.googleResult = GoogleSignInResult.SecondFactorNeeded
        continueWithGoogle()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.account_back)).performClick()
        compose.onNodeWithText(CODE_STEP_ENDED).assertDoesNotExist()
    }

    // trace: M2-367 AUTH-07.5

    /** M2-367: a sign-in that worked keeps the email, its button off, until the app leaves; then the form is empty. */
    @Test
    fun anEmailSignInKeepsTheFormUntilTheAppLeavesIt() {
        nameRead = CompletableDeferred()
        openEmailScreen()
        signInByEmail()
        signedIn(true)
        compose.onNodeWithTag(EMAIL_FIELD_TAG).assert(hasText("sam@example.com"))
        compose.onNodeWithTag(PASSWORD_FIELD_TAG).drawnText() shouldBe "•••••••"
        compose.onNodeWithTag(SIGN_IN_BUTTON_TAG).assertIsNotEnabled()

        compose.activityRule.scenario.recreate() // a rotation is not leaving
        compose.onNodeWithTag(EMAIL_FIELD_TAG).assert(hasText("sam@example.com"))
        compose.onNodeWithTag(SIGN_IN_BUTTON_TAG).assertIsNotEnabled()

        leaveForTheNameStep()
        model<EmailSignInViewModel>().uiState.value shouldBe EmailSignInUiState() // before any sign-out
        signedIn(false)
        openEmailScreen()
        assertTheEmailFormIsFresh()
    }

    /** M2-367: the session ends by itself before the lists came. */
    @Test
    fun aSessionThatEndsBeforeTheAppLeftSignInLeavesAnEmptyFormThatWorks() {
        nameRead = CompletableDeferred()
        openEmailScreen()
        signInByEmail()
        signedIn(true)
        signedIn(false)
        assertTheEmailFormIsFresh()
    }

    // trace: M2-367 AUTH-07.5

    @Test
    fun continueWithGoogleStaysOffUntilTheAppLeavesSignIn() {
        nameRead = CompletableDeferred()
        continueWithGoogle()
        signedIn(true)
        val google = compose.activity.getString(R.string.signin_google)
        compose.onNodeWithText(google).assertIsNotEnabled()

        leaveForTheNameStep()
        model<SignInViewModel>().uiState.value shouldBe SignInUiState() // before any sign-out
        signedIn(false)
        compose.onNodeWithText(google).assertIsEnabled()
    }

    @Test
    fun aSessionThatEndsBeforeTheAppLeftSignInFreesTheGoogleButton() {
        nameRead = CompletableDeferred()
        continueWithGoogle()
        signedIn(true)
        signedIn(false)
        compose.onNodeWithText(compose.activity.getString(R.string.signin_google)).assertIsEnabled()
    }

    // trace: M2-374 AUTH-02.2 AUTH-02.3

    /** M2-374: the real activity tells of a session that ended with a change unsent, until someone signs in. */
    @Test
    fun aSessionThatEndsByItselfIsToldOfOnSignInUntilSomeoneSignsIn() {
        hilt.inject()
        nameRead = CompletableDeferred() // the app stays on sign-in
        gateAnswers.complete(Unit)
        val ended = compose.activity.getString(R.string.signin_session_ended_unsent)
        val google = compose.activity.getString(R.string.signin_google)
        compose.waitUntil(START_TIMEOUT_MS) { compose.onAllNodesWithText(google).fetchSemanticsNodes().isNotEmpty() }
        signedIn(true)
        compose.waitUntil(START_TIMEOUT_MS) { noted() == SessionNote.Open }
        compose.onNodeWithText(ended).assertDoesNotExist()
        queued.queued("list", null, Wanted())
        signedIn(false)
        compose.waitUntil(START_TIMEOUT_MS) { compose.onAllNodesWithText(ended).fetchSemanticsNodes().isNotEmpty() }
        signedIn(true)
        compose.waitUntil(START_TIMEOUT_MS) { compose.onAllNodesWithText(ended).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText(google).assertExists()
    }

    private fun noted() = runBlocking { sessionNotes.note().first() }

    // trace: M2-367 AUTH-07.5

    /** A new account is signed in before create account answers: the form stays meanwhile. */
    @Test
    fun createAccountKeepsItsFormWhileTheNewAccountIsSignedIn() {
        nameRead = CompletableDeferred()
        nameWrite = CompletableDeferred()
        createAccount()
        signedIn(true)
        compose.onNodeWithTag(CREATE_ACCOUNT_NAME_TAG).assert(hasText("Sam"))
        compose.onNodeWithTag(CREATE_ACCOUNT_EMAIL_TAG).assert(hasText("sam@example.com"))
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).assertIsNotEnabled()

        leaveForTheNameStep()
        model<CreateAccountViewModel>().uiState.value shouldBe CreateAccountUiState() // before any sign-out
        signedIn(false)
        openEmailScreen()
        compose.onNodeWithText(compose.activity.getString(R.string.email_signin_create)).performClick()
        compose.onNodeWithTag(CREATE_ACCOUNT_EMAIL_TAG).assert(hasText(""))
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).assertIsEnabled()
    }

    @Test
    fun aSessionThatEndsWhileCreateAccountRunsLeavesAnEmptyFormThatWorks() {
        nameRead = CompletableDeferred()
        nameWrite = CompletableDeferred()
        createAccount()
        signedIn(true)
        signedIn(false)
        compose.onNodeWithTag(CREATE_ACCOUNT_EMAIL_TAG).assert(hasText(""))
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).assertIsEnabled()
    }

    // trace: M2-368 AUTH-05.8

    /** Create account with the password of an account with two-step verification goes on to the code step. */
    @Test
    fun createAccountWithTheOwnAccountsPasswordShowsTheCodeScreen() {
        fakePasswords.createUserAnswer = PasswordAnswer.EmailInUse
        fakePasswords.signInAnswer = PasswordAnswer.SecondFactorRequired
        createAccount()
        val title = compose.activity.getString(R.string.second_factor_title)
        compose.waitUntil(START_TIMEOUT_MS) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }

        // The request is spent: a later sign-in that needs a code gets its own screen.
        val back = compose.activity.getString(R.string.account_back)
        repeat(2) { compose.onNodeWithContentDescription(back).performClick() }
        signInByEmail()
        compose.waitUntil(START_TIMEOUT_MS) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
    }

    private inline fun <reified T : ViewModel> model(): T = ViewModelProvider(compose.activity)[T::class.java]

    // trace: M2-367.1 AUTH-08.5

    /** M2-367.1: the typed email goes along to Reset password and back, by the arrow and by system Back. */
    @Test
    fun theTypedEmailGoesAlongToResetPasswordAndBack() {
        openEmailScreen()
        compose.onNodeWithTag(EMAIL_FIELD_TAG).performTextInput("sam@example.com")
        openReset()
        compose.onNode(hasSetTextAction()).assert(hasText("sam@example.com"))
        compose.onNode(hasSetTextAction()).performTextReplacement("kim@example.com")
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.account_back)).performClick()
        compose.onNodeWithTag(EMAIL_FIELD_TAG).assert(hasText("kim@example.com"))

        openReset()
        compose.onNode(hasSetTextAction()).performTextReplacement("ann@example.com")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag(EMAIL_FIELD_TAG).assert(hasText("ann@example.com"))
    }

    /** M2-367.1: an empty email does not write over a typed one, either way. */
    @Test
    fun anEmptyEmailDoesNotWriteOverATypedOne() {
        openEmailScreen()
        openReset()
        compose.onNode(hasSetTextAction()).performTextInput("sam@example.com")
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.account_back)).performClick()
        compose.onNodeWithTag(EMAIL_FIELD_TAG).performTextReplacement("")
        openReset()
        compose.onNode(hasSetTextAction()).assert(hasText("sam@example.com"))
        compose.onNode(hasSetTextAction()).performTextReplacement("")
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.account_back)).performClick()
        compose.onNodeWithTag(EMAIL_FIELD_TAG).performTextReplacement("kim@example.com")
        openReset()
        compose.onNode(hasSetTextAction()).performTextReplacement("")
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.account_back)).performClick()
        compose.onNodeWithTag(EMAIL_FIELD_TAG).assert(hasText("kim@example.com"))
    }

    /** M2-367.1: an email carried over while the lists had not come yet is gone after a sign-out too. */
    @Test
    fun anEmailCarriedWhileSignedInIsGoneAfterASignOut() {
        nameRead = CompletableDeferred()
        openEmailScreen()
        signInByEmail()
        signedIn(true)
        openReset()
        leaveForTheNameStep()
        model<ResetPasswordViewModel>().uiState.value shouldBe ResetPasswordUiState() // before any sign-out
        signedIn(false)
        openEmailScreen()
        compose.onNodeWithTag(EMAIL_FIELD_TAG).assert(hasText(""))
        openReset()
        compose.onNode(hasSetTextAction()).assert(hasText(""))
    }

    /** M2-367.1: the same when the session ends while Reset password is open. */
    @Test
    fun aSessionThatEndsOnResetPasswordLeavesBothFormsEmpty() {
        nameRead = CompletableDeferred()
        openEmailScreen()
        signInByEmail()
        signedIn(true)
        openReset()
        signedIn(false)
        compose.onNode(hasSetTextAction()).assert(hasText(""))
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.account_back)).performClick()
        compose.onNodeWithTag(EMAIL_FIELD_TAG).assert(hasText(""))
    }

    private fun openEmailScreen() {
        gateAnswers.complete(Unit)
        val useEmail = compose.activity.getString(R.string.signin_email)
        compose.waitUntil(START_TIMEOUT_MS) { compose.onAllNodesWithText(useEmail).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(useEmail).performClick()
    }

    private fun openReset() {
        compose.onNodeWithText(compose.activity.getString(R.string.email_signin_forgot)).performClick()
    }

    private fun signInByEmail() {
        compose.onNodeWithTag(EMAIL_FIELD_TAG).performTextInput("sam@example.com")
        compose.onNodeWithTag(PASSWORD_FIELD_TAG).performTextInput("hunter2")
        compose.onNodeWithTag(SIGN_IN_BUTTON_TAG).performClick()
    }

    private fun createAccount() {
        openEmailScreen()
        compose.onNodeWithText(compose.activity.getString(R.string.email_signin_create)).performClick()
        compose.onNodeWithTag(CREATE_ACCOUNT_NAME_TAG).performTextInput("Sam")
        compose.onNodeWithTag(CREATE_ACCOUNT_EMAIL_TAG).performTextInput("sam@example.com")
        compose.onNodeWithTag(CREATE_ACCOUNT_PASSWORD_TAG).performTextInput("twelve chars!")
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).performScrollTo().performClick()
    }

    private fun signedIn(value: Boolean) {
        compose.runOnIdle { (session as FakeSessionState).signedIn = value }
        compose.waitForIdle()
    }

    /** The name gate answers that there is no name, so the app leaves sign-in for the name step. */
    private fun leaveForTheNameStep() {
        nameRead.complete(false)
        val title = compose.activity.getString(R.string.gate_name_title)
        compose.waitUntil(START_TIMEOUT_MS) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertTheEmailFormIsFresh() {
        compose.onNodeWithTag(EMAIL_FIELD_TAG).assert(hasText(""))
        compose.onNodeWithTag(PASSWORD_FIELD_TAG).drawnText() shouldBe ""
        compose.onNodeWithTag(SIGN_IN_BUTTON_TAG).assertIsEnabled()
    }

    private fun continueWithGoogle() {
        gateAnswers.complete(Unit)
        val button = compose.activity.getString(R.string.signin_google)
        compose.waitUntil(START_TIMEOUT_MS) { compose.onAllNodesWithText(button).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(button).performClick()
        compose.waitForIdle()
    }

    private fun viewLink(link: String) =
        Intent(Intent.ACTION_VIEW, Uri.parse(link)).setClass(compose.activity, MainActivity::class.java)

    /** M1-20.1 (HH-03): a link that starts the app, or reaches the running one, is the pending invite. */
    @Test
    fun anInviteLinkThatStartsOrReachesTheActivityBecomesThePendingInvite() {
        hilt.inject()
        pendingInvite.code.value shouldBe null
        val activity = Robolectric.buildActivity(MainActivity::class.java, viewLink(InviteLink.of(CODE))).setup()
        pendingInvite.code.value shouldBe CODE
        pendingInvite.clear()
        activity.newIntent(viewLink(InviteLink.of(CODE)))
        pendingInvite.code.value shouldBe CODE
        activity.newIntent(viewLink("https://evil.example/invite/$CODE"))
        pendingInvite.code.value shouldBe CODE
    }

    /**
     * M2-316: an activity started afresh from Recents still has the intent of the link that first started it, which
     * was dealt with then.
     * trace: M2-316
     */
    @Test
    fun aLinkOfferedAgainFromRecentsIsIgnored() {
        hilt.inject()
        val old = viewLink(InviteLink.of(CODE)).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        val activity = Robolectric.buildActivity(MainActivity::class.java, old).setup()
        pendingInvite.code.value shouldBe null
        activity.newIntent(viewLink(InviteLink.of(CODE))) // a tap on a link is a new one
        pendingInvite.code.value shouldBe CODE
    }

    /**
     * M1-20.1: a new process gets the saved pending code back (R1-02), but an older activity's bundle never replaces
     * what this process did: a code the join cleared stays cleared (R3-01).
     */
    @Test
    fun aSavedPendingInviteComesBackInANewProcessButNotAfterThisProcessClearedIt() {
        hilt.inject()
        val saved = Bundle().apply { putString(PENDING_INVITE_LINK, InviteLink.of(CODE)) }
        val restored = Robolectric.buildActivity(MainActivity::class.java).setup(saved)
        pendingInvite.code.value shouldBe CODE
        val resaved = Bundle().also { restored.saveInstanceState(it) }
        resaved.getString(PENDING_INVITE_LINK) shouldBe InviteLink.of(CODE)
        pendingInvite.clear()
        Robolectric.buildActivity(MainActivity::class.java, viewLink(InviteLink.of(CODE))).setup(resaved)
        pendingInvite.code.value shouldBe null
    }

    /**
     * M2-168: the account a two-step key was given to comes back in a new process, into the one note that the view
     * model shares with the activity.
     * trace: M2-168 AUTH-09.9
     */
    @Test
    fun theNoteOfATwoStepKeyComesBackInANewProcess() {
        hilt.inject()
        val saved = Bundle().apply { putString(TOTP_KEY_GIVEN_TO, "ann@example.com") }
        val restored = Robolectric.buildActivity(MainActivity::class.java).setup(saved)
        val resaved = Bundle().also { restored.saveInstanceState(it) }
        resaved.getString(TOTP_KEY_GIVEN_TO) shouldBe "ann@example.com"
        totpKeyNote.account shouldBe "ann@example.com"
    }

    /**
     * M1-88: Google's account picker (from sign-in) opens in MainActivity while it is started, because MainActivity
     * adds the app's one [StartedActivity] to its own lifecycle. Its stop clears it, and a recreated MainActivity (a
     * rotation, say) is the one the picker opens in next.
     */
    @Test
    fun theAccountPickerOpensInTheStartedMainActivity() {
        hilt.inject()
        val scenario = compose.activityRule.scenario
        val first = compose.activity
        startedActivity.current() shouldBeSameInstanceAs first

        scenario.moveToState(Lifecycle.State.CREATED)
        startedActivity.current() shouldBe null
        scenario.moveToState(Lifecycle.State.RESUMED)
        startedActivity.current() shouldBeSameInstanceAs first

        scenario.recreate()
        compose.activity shouldNotBeSameInstanceAs first
        startedActivity.current() shouldBeSameInstanceAs compose.activity
    }

    /**
     * M1-88: the picker's own translucent activity opens above MainActivity, which only pauses, and closes again.
     * Application-wide activity callbacks would see that activity too: its stop would clear MainActivity while it stays
     * started, and the next sign-in would find no activity.
     */
    @Test
    fun thePickersOwnActivityAboveMainActivityChangesNothing() {
        hilt.inject()
        val scenario = compose.activityRule.scenario
        val main = compose.activity
        val picker = Robolectric.buildActivity(Activity::class.java)

        scenario.moveToState(Lifecycle.State.STARTED)
        picker.setup()
        startedActivity.current() shouldBeSameInstanceAs main
        picker.pause()
        scenario.moveToState(Lifecycle.State.RESUMED)
        picker.stop().destroy()

        startedActivity.current() shouldBeSameInstanceAs main
    }

    /**
     * M1-89: MainActivity starts the process's one signed-out cleanup once the root is ready, so a signed-out start
     * deletes a copy that a session left on the phone before anyone signs in on it. The root is ready from the stored
     * minimum (M2-45), and the cleanup does not wait for the config read: sign-in is already on screen then (R1-01 of
     * PR 1216; the read the clear cuts is made again, #407). A recreated MainActivity starts no second watcher.
     */
    @Test
    fun theSignedOutCleanupRunsBeforeASignInWhileTheConfigReadIsStillRunning() {
        hilt.inject()
        compose.waitUntil(START_TIMEOUT_MS) { "cleared" in steps }
        fakeAuthentication.googleIdTokens shouldBe emptyList()
        runBlocking { googleSignIn() }
        fakeAuthentication.googleIdTokens shouldBe listOf("fake-google-id-token")
        steps shouldBe listOf("clear", "cleared")
        val scope = applicationScope.coroutineContext.job
        val watchers = scope.children.count()

        compose.activityRule.scenario.recreate()

        scope.children.count() shouldBe watchers
        steps shouldBe listOf("clear", "cleared")
    }

    private companion object {
        const val START_TIMEOUT_MS = 5_000L
    }
}

private const val CODE_STEP_ENDED = "Two-step verification was not finished. Sign in again."
private const val CODE = "Kq3ZtW9xLm2RbV7nPc4D_Zx8Qw1Er5Ty3Ui7Op9As2D"
