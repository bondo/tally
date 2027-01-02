package dk.bjarkebjarke.tally.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.TallyTheme

const val DELETION_GOES_ON_TAG = "deletion_goes_on"

/**
 * What a start shows while it goes on with an account deletion (AUTH-04.5, M3-13.3.1.1): a day's share can take
 * minutes, and with nothing on the screen people would leave. The words are Account's ([DeleteAccountRunning]).
 */
@Composable
internal fun DeletionGoesOnScreen() {
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(Sizes.screenGutter)
            .testTag(DELETION_GOES_ON_TAG),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.Center)) {
            DeleteAccountRunning()
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun DeletionGoesOnScreenPreview() {
    TallyTheme { Surface(Modifier.fillMaxSize()) { DeletionGoesOnScreen() } }
}
