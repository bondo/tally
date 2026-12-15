package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.Modifier

/** The bottom inset the item sheets' content keeps clear (bug #958). */
internal fun Modifier.itemSheetInsets(): Modifier = navigationBarsPadding()
