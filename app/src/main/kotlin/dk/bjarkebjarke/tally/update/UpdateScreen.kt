package dk.bjarkebjarke.tally.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.OverhangMark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.SignInMarkSize
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme

/** The mark above the title (wireframe 41), for tests. */
const val UPDATE_MARK_TAG = "update_mark"

/** The download icon in the button (wireframe 41), for tests. */
const val UPDATE_BUTTON_ICON_TAG = "update_button_icon"

/** Tally on Google Play: the store app link, and the web page when no store app handles it (M1-216). */
const val MARKET_URL = "market://details?id=dk.bjarkebjarke.tally"
const val PLAY_URL = "https://play.google.com/store/apps/details?id=dk.bjarkebjarke.tally"

/**
 * START-01, wireframe 41: the full-screen "Update the app" shown before sign-in when this version is below the minimum.
 * No back and no skip: it is the only step on the stack, and its only action opens Tally on Google Play.
 */
@Composable
fun UpdateScreen(modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    Column(
        // Scrolls, so the note stays reachable at large text (M2-130).
        modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(Sizes.screenGutter),
        verticalArrangement = Arrangement.spacedBy(Spacing.l, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OverhangMark(Modifier.size(SignInMarkSize).testTag(UPDATE_MARK_TAG))
        Text(
            stringResource(R.string.gate_update_title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.gate_update_body),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Button({ openPlayListing(uriHandler) }, Modifier.fillMaxWidth().padding(top = Spacing.s)) {
            Icon(painterResource(R.drawable.ic_system_update), null, Modifier.testTag(UPDATE_BUTTON_ICON_TAG))
            Spacer(Modifier.width(Spacing.s))
            Text(stringResource(R.string.gate_update_button))
        }
        Text(
            stringResource(R.string.gate_update_note),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Opens the store app on Tally's listing; with no store app the handler throws, so the https Play page is tried next.
 * If nothing can open either link the screen stays as it is: it has no other action.
 */
internal fun openPlayListing(uriHandler: UriHandler) {
    try {
        uriHandler.openUri(MARKET_URL)
    } catch (_: IllegalArgumentException) {
        try {
            uriHandler.openUri(PLAY_URL)
        } catch (_: IllegalArgumentException) {
            // Nothing can open the link: the screen stays as it is.
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun UpdateScreenPreview() {
    TallyTheme { Surface(Modifier.fillMaxSize()) { UpdateScreen() } }
}
