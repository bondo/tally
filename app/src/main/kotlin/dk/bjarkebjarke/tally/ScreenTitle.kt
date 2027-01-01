package dk.bjarkebjarke.tally

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark

/** A top bar's title: a heading on one line, as the actions beside it leave less room for it (M2-412.3). */
@Composable
internal fun ScreenTitle(text: String) {
    Text(text, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Preview(locale = "da", widthDp = 120)
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ScreenTitlePreview() {
    TallyTheme { ScreenTitle("Arkiverede lister") }
}
