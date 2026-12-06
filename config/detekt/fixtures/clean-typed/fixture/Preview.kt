package fixture

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

// UnusedPrivateMember ignores @Preview: a preview is only called by the IDE tooling.
@Preview
@Composable
private fun GreetingPreview() {
    Text("hello")
}
