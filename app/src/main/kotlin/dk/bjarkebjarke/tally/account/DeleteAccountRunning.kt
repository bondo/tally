package dk.bjarkebjarke.tally.account

import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme

/** Says that the deletion runs, which can take long (M2-316), where it is seen without scrolling. */
@Composable
internal fun DeleteAccountRunning() {
    Text(
        stringResource(R.string.delete_account_running),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun DeleteAccountRunningPreview() {
    TallyTheme {
        Surface { DeleteAccountRunning() }
    }
}
