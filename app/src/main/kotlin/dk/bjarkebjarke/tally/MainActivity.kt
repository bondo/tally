package dk.bjarkebjarke.tally

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import dk.bjarkebjarke.tally.domain.session.SignedOutCleanup
import dk.bjarkebjarke.tally.household.HouseholdRoute
import dk.bjarkebjarke.tally.household.HouseholdViewModel
import dk.bjarkebjarke.tally.session.StartedActivity
import dk.bjarkebjarke.tally.signin.CreateAccountRoute
import dk.bjarkebjarke.tally.signin.CreateAccountViewModel
import dk.bjarkebjarke.tally.signin.EmailSignInActions
import dk.bjarkebjarke.tally.signin.EmailSignInRoute
import dk.bjarkebjarke.tally.signin.EmailSignInViewModel
import dk.bjarkebjarke.tally.signin.ResetPasswordRoute
import dk.bjarkebjarke.tally.signin.ResetPasswordViewModel
import dk.bjarkebjarke.tally.signin.SignInFlow
import dk.bjarkebjarke.tally.signin.SignInRoute
import dk.bjarkebjarke.tally.signin.SignInViewModel
import dk.bjarkebjarke.tally.signin.VerifyEmailGateRoute
import dk.bjarkebjarke.tally.signin.VerifyEmailRoute
import dk.bjarkebjarke.tally.signin.VerifyEmailViewModel
import dk.bjarkebjarke.tally.start.StartUiState
import dk.bjarkebjarke.tally.start.StartViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val start: StartViewModel by viewModels()
    private val signInModel: SignInViewModel by viewModels()
    private val emailSignInModel: EmailSignInViewModel by viewModels()
    private val createAccountModel: CreateAccountViewModel by viewModels()
    private val resetPasswordModel: ResetPasswordViewModel by viewModels()
    private val verifyEmailModel: VerifyEmailViewModel by viewModels()
    private val householdModel: HouseholdViewModel by viewModels()

    @Inject
    lateinit var startedActivity: StartedActivity

    @Inject
    lateinit var signedOutCleanup: SignedOutCleanup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // M1-89: once the start-up root is ready, the copy on the phone goes whenever nobody is signed in. Not before:
        // the update gate reads config/app (M1-82) through the Firestore instance that a clear terminates. Only that
        // first read is ordered: a later one (back in the app after 5 s or more) can meet the clear of Firebase's own
        // sign-out, and the root keeps its screen for up to the gate's 5 s limit.
        lifecycleScope.launch {
            start.uiState.first { it is StartUiState.Ready }
            signedOutCleanup.start()
        }
        // M1-88: Credential Manager opens Google's account picker in this activity while it is started.
        lifecycle.addObserver(startedActivity)
        enableEdgeToEdge()
        setContent {
            TallyApp(
                start,
                household = { onBack -> HouseholdRoute(householdModel, onBack) },
                verifyEmail = {
                    VerifyEmailGateRoute(createAccountModel) { onSignedOut ->
                        VerifyEmailRoute(verifyEmailModel, onSignedOut = onSignedOut)
                    }
                },
                signIn = {
                    val created by createAccountModel.uiState.collectAsStateWithLifecycle()
                    SignInFlow(
                        signIn = { onEmail -> SignInRoute(signInModel, onEmail) },
                        emailSignIn = { onBack, onCreate, onForgot ->
                            EmailSignInRoute(
                                emailSignInModel,
                                EmailSignInActions(onBack, onForgotPassword = onForgot, onCreateAccount = onCreate),
                            )
                        },
                        createAccount = { onBack -> CreateAccountRoute(createAccountModel, onBack) },
                        resetPassword = { onBack -> ResetPasswordRoute(resetPasswordModel, onBack) },
                        checkYourEmail = created.checkYourEmail,
                        verifyEmail = {
                            VerifyEmailRoute(
                                verifyEmailModel,
                                email = created.checkedEmail,
                                onSignedOut = createAccountModel::checkYourEmailShown,
                            )
                        },
                    )
                },
            )
        }
    }
}
