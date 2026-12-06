package fixture

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

// A stateless screen keeps explicit event lambdas (state hoisting); its LongParameterList exemption is tested by
// clean-typed/fixture/ComposeLongParams.kt, because detekt 2 runs that rule only with type resolution.
@Composable
fun StatelessScreen(
    title: String,
    subtitle: String,
    items: List<String>,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
    onRename: (String) -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Text(title + subtitle + items.joinToString(), modifier = modifier)
    onAdd()
    onRemove(title)
    onRename(subtitle)
    onShare()
}
