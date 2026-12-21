package dk.bjarkebjarke.tally.secondfactor

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

const val SECOND_FACTOR_TITLE_TAG = "second_factor_title"
const val SECOND_FACTOR_CODE_TAG = "second_factor_code"
const val SECOND_FACTOR_VERIFY_TAG = "second_factor_verify"

/** Stub: the code screen of M2-49.5.4 (wireframe 31) lands with the next commit. */
@Composable
fun SecondFactorRoute(
    viewModel: SecondFactorViewModel,
    onBack: () -> Unit,
    onDone: () -> Unit,
    onStartAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Text(
        viewModel.uiState.value.code,
        modifier.clickable {
            onBack()
            onDone()
            onStartAgain()
        },
    )
}
