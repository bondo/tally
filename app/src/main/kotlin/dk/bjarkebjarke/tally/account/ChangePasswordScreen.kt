package dk.bjarkebjarke.tally.account

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

const val CHANGE_PASSWORD_TITLE_TAG = "change_password_title"
const val CHANGE_PASSWORD_BUTTON_TAG = "change_password_button"

/** What typing, the two show buttons and "Change password" do. */
data class ChangePasswordEdits(
    val onCurrent: (String) -> Unit,
    val onNew: (String) -> Unit,
    val onToggleCurrent: () -> Unit,
    val onToggleNew: () -> Unit,
    val onChange: () -> Unit,
)

/** Stand-in (test-first). */
@Composable
fun ChangePasswordRoute(
    viewModel: ChangePasswordViewModel,
    onBack: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) = ChangePasswordScreen(viewModel.uiState.value, onBack, ChangePasswordEdits({}, {}, {}, onDone, {}), modifier)

/** Stand-in (test-first). */
@Composable
fun ChangePasswordScreen(
    state: ChangePasswordUiState,
    onBack: () -> Unit,
    edits: ChangePasswordEdits,
    modifier: Modifier = Modifier,
) = Box(modifier.testTag(state.toString()).clickable(onClick = onBack)) { Button(edits.onChange) {} }
