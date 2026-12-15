package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The bottom inset the item sheets' content keeps clear (bug #958): the navigation bar, or the keyboard when taller.
 * The keyboard inset is read as it animates, so the content rises with the keyboard in one movement instead of
 * waiting for the keyboard to finish and then jumping above it.
 */
@Composable
internal fun Modifier.itemSheetInsets(): Modifier =
    windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
