package dk.bjarkebjarke.tally.openlist

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.android.asCoroutineDispatcher

/**
 * Work that waits its turn instead of running at once, as the app's background dispatcher makes it (M2-129); posted to
 * the main looper, so a Compose test's idling sees it.
 */
internal fun offTheCallersThread() = OpenListWork(background = Handler(Looper.getMainLooper()).asCoroutineDispatcher())
