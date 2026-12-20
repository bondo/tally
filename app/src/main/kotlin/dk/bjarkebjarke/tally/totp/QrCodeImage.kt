package dk.bjarkebjarke.tally.totp

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
fun QrCodeImage(
    text: String,
    description: String,
    modifier: Modifier = Modifier,
) = Text(text + description, modifier)
