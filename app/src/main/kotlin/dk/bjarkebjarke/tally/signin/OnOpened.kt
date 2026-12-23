package dk.bjarkebjarke.tally.signin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * Runs [opened] once each time the screen comes into view. The saved flag keeps a recreated activity (rotation, theme,
 * language), whose view model lives on, from counting as an opening.
 */
@Composable
internal fun OnOpened(opened: () -> Unit) {
    var told by rememberSaveable { mutableStateOf(false) }
    SideEffect(Unit) {
        if (!told) {
            told = true
            opened()
        }
    }
}
