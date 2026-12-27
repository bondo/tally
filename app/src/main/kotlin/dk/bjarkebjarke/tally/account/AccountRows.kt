package dk.bjarkebjarke.tally.account

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme

/**
 * A touchable row of Account: [title] over an optional [body]; [tint] colours the title and the leading icon;
 * [announced] makes a screen reader say the row again when its text changes.
 */
@Composable
internal fun ActionRow(
    title: Int,
    icons: RowIcons,
    body: String? = null,
    enabled: Boolean = true,
    tint: Color? = null,
    announced: Boolean = false,
    onClick: () -> Unit,
) = Row(
    Modifier
        .semantics { if (announced) liveRegion = LiveRegionMode.Polite }
        .fillMaxWidth()
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = Sizes.listRowMin)
        .padding(horizontal = Sizes.screenGutter, vertical = Spacing.s),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(Spacing.l),
) {
    LeadingIcon(icons.leading, tint ?: MaterialTheme.colorScheme.onSurfaceVariant)
    RowText(title, body, Modifier.weight(1f), tint ?: MaterialTheme.colorScheme.onSurface)
    // Decoration: the title and the role already say what the row does.
    icons.trailing?.let {
        Icon(painterResource(it), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** "Sign out" waits while one runs, and says so when that one takes long (M2-381.1). */
@Composable
internal fun SignOutRow(
    state: AccountUiState,
    onClick: () -> Unit,
) = ActionRow(
    R.string.account_sign_out,
    RowIcons(R.drawable.ic_logout),
    stringResource(if (state.takingLong) R.string.account_sign_out_slow else R.string.account_sign_out_body),
    enabled = !state.signingOut,
    // TalkBack reads the row again when its text changes to the slow one.
    announced = state.takingLong,
    onClick = onClick,
)

/** Privacy Q3: the whole row is the switch; it is off until the user turns it on. */
@Composable
internal fun CrashReportsRow(
    on: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(on, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = Sizes.listRowMin)
            .padding(horizontal = Sizes.screenGutter, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        LeadingIcon(R.drawable.ic_bug_report, MaterialTheme.colorScheme.onSurfaceVariant)
        RowText(R.string.account_crash_title, stringResource(R.string.account_crash_body), Modifier.weight(1f))
        Switch(on, null)
    }
}

/** The app's [version], below the last row (wireframe 18). */
@Composable
internal fun VersionLine(version: String) {
    Text(
        stringResource(R.string.account_version, version),
        Modifier.fillMaxWidth().padding(Sizes.screenGutter),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun LeadingIcon(
    icon: Int,
    tint: Color,
) = Icon(painterResource(icon), null, Modifier.size(Sizes.icon), tint)

@Composable
private fun RowText(
    title: Int,
    body: String?,
    modifier: Modifier = Modifier,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.Center) {
        Text(
            stringResource(title),
            color = titleColor,
            // A long Danish word at a large font size breaks between its parts, with a hyphen.
            style = MaterialTheme.typography.bodyLarge.copy(hyphens = Hyphens.Auto, lineBreak = LineBreak.Paragraph),
        )
        body?.let {
            Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun AccountRowsPreview() {
    TallyTheme {
        Surface {
            Column {
                ActionRow(
                    R.string.account_change_password,
                    icons = RowIcons(R.drawable.ic_password, R.drawable.ic_chevron_right),
                ) {}
                CrashReportsRow(on = true, onChange = {})
                VersionLine("1.0.0")
            }
        }
    }
}
