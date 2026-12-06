package fixture

// A stateless screen keeps explicit event lambdas (state hoisting), so LongParameterList ignores @Composable
// (owner decision, #217). Detekt 2 runs the rule only with type resolution, hence this typed fixture.
@Composable
fun StatelessScreen(
    title: String,
    subtitle: String,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
    onRename: (String) -> Unit,
    onShare: () -> Unit,
    content: @Composable () -> Unit,
) {
    onAdd()
    onRemove(title)
    onRename(subtitle)
    onShare()
    content()
}
