package dk.bjarkebjarke.tally.totp

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

const val TOTP_WARNING_TAG = "totp_warning"
const val TOTP_SETUP_TITLE_TAG = "totp_setup_title"
const val TOTP_CODE_TAG = "totp_code"
const val TOTP_TURN_ON_TAG = "totp_turn_on"

/** Stub: the route is written after its test (M2-49.5.2). */
@Composable
fun TotpEnrolRoute(
    viewModel: TotpEnrolViewModel,
    onBack: () -> Unit,
    onDone: () -> Unit,
    onStartAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    check(listOf(viewModel, onBack, onDone, onStartAgain).isNotEmpty())
    Box(modifier)
}
