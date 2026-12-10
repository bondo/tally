package dk.bjarkebjarke.tally.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.EmptyStateBubble
import dk.bjarkebjarke.tally.EmptyStateIcon
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme

/** M2-42: the startup measurement (M2-43) finds the home by it with uiautomator (ScriptTagsTest fixes it). */
const val HOME_TAG = "home"

/**
 * The M1 home (Q1 A, see #194): the Lists screen of wireframe 02 in its empty state, without "Create list"; M2 fills
 * it. The top bar's household icon (M1-19.3) opens the household screen through [onHousehold]; the avatar (M1-123)
 * shows [avatarInitial] and opens Account through [onAccount]; without an Account to open there is no avatar button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    modifier: Modifier = Modifier,
    onHousehold: () -> Unit = {},
    avatarInitial: String = "",
    onAccount: (() -> Unit)? = null,
) {
    val accountDescription = stringResource(R.string.account_open)
    Scaffold(
        modifier.testTag(HOME_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.lists_title), Modifier.semantics { heading() }) },
                actions = {
                    IconButton(onHousehold) {
                        Icon(painterResource(R.drawable.ic_home), stringResource(R.string.home_household))
                    }
                    if (onAccount != null) {
                        IconButton(onAccount) {
                            Surface(
                                Modifier.size(Sizes.icon + Spacing.s).clearAndSetSemantics {
                                    contentDescription = accountDescription
                                },
                                CircleShape,
                                MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(avatarInitial, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = Spacing.xxl, vertical = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.m, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                Modifier.padding(bottom = Spacing.s).size(EmptyStateBubble),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_checklist), null, Modifier.size(EmptyStateIcon))
                }
            }
            Text(
                stringResource(R.string.lists_empty_title),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(R.string.lists_empty_body),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun HomeScreenPreview() {
    TallyTheme { HomeScreen() }
}
