package dk.bjarkebjarke.tally.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme

/**
 * Wireframes 54 and 55 (LIST-01.9, .14): a card with the text and "Try again". The text is a polite live region until
 * the card has been off the screen, so that scrolling back to it reads nothing; a new [PartialNotice.told] reads it
 * again. The log of changes has the same card with its own [text] (LIST-08.12).
 */
@Composable
internal fun PartialReadCard(
    notice: PartialNotice,
    heard: Heard,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    text: String = stringResource(R.string.lists_partial),
) {
    Surface(
        modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(start = Spacing.l, top = Spacing.m, end = Spacing.l, bottom = Spacing.xs)) {
            val style = MaterialTheme.typography.bodyMedium
            val firstLine = with(LocalDensity.current) { style.lineHeight.toDp() }
            Row {
                Icon(
                    painterResource(R.drawable.ic_error),
                    null,
                    Modifier.padding(end = Spacing.m).height(firstLine).wrapContentHeight(unbounded = true),
                )
                key(notice.told) {
                    DisposableEffect(Unit) { onDispose { heard.told = notice.told } }
                    val live =
                        if (notice.told == heard.told) {
                            Modifier
                        } else {
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        }
                    Text(text, live.weight(1f), style = style)
                }
            }
            TextButton(
                onRetry,
                Modifier.align(Alignment.End),
                enabled = !notice.retrying,
                colors =
                    ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        disabledContentColor = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = DISABLED_ALPHA),
                    ),
            ) {
                Text(stringResource(R.string.household_retry))
            }
        }
    }
}

/** Material's opacity of disabled content (wireframe 55). */
private const val DISABLED_ALPHA = 0.38f

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun PartialReadCardPreview() {
    TallyTheme { PartialReadCard(PartialNotice(1), Heard(), onRetry = {}) }
}
