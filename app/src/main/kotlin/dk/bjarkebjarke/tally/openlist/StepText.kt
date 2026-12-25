package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable

/** The message of flow.md 5.1 for [stepped]. */
@Composable
@ReadOnlyComposable
internal fun stepText(stepped: OpenListNotice.Stepped): String = stepped.step.toString()
