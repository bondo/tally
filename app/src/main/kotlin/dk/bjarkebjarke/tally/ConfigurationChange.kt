package dk.bjarkebjarke.tally

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable

/**
 * Whether the activity is being recreated for a configuration change (rotation, theme, language), read when a route
 * leaves the composition: a route that clears its state on leaving keeps it then, as its view model outlives the
 * recreation.
 */
@Composable
@ReadOnlyComposable
fun rememberConfigurationChange(): () -> Boolean {
    val activity = LocalActivity.current
    return { activity?.isChangingConfigurations == true }
}
