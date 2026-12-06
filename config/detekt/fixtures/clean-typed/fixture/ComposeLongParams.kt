package fixture

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

// A stateless screen keeps explicit event lambdas (state hoisting), so LongParameterList ignores @Composable.
@Composable
fun statelessScreen(
    title: String,
    subtitle: String,
    items: List<String>,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
    onRename: (String) -> Unit,
    onShare: () -> Unit,
): String {
    onAdd()
    onRemove(title)
    onRename(subtitle)
    onShare()
    return remember { title + subtitle + items.joinToString() }
}
