package dk.bjarkebjarke.tally.openlist

import android.view.View
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** The root view of every window (the activity's and each dialog's); Robolectric keeps them in WindowManagerGlobal. */
private fun windowRoots(): List<View> {
    val global = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
    val names = global.javaClass.getMethod("getViewRootNames").invoke(global) as Array<*>
    val root = global.javaClass.getMethod("getRootView", String::class.java)
    return names.map { root.invoke(global, it) as View }
}

/** Dispatches a fake keyboard inset of [px] to every window, as the system does when the keyboard moves. */
internal fun ComposeTestRule.dispatchImeInset(px: Int) =
    runOnUiThread {
        val insets =
            WindowInsetsCompat
                .Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px))
                .setVisible(WindowInsetsCompat.Type.ime(), px > 0)
                .build()
        windowRoots().forEach { ViewCompat.dispatchApplyWindowInsets(it, insets) }
    }

/**
 * Dispatches a navigation bar of [px] on the right ([onLeft]: left) to every window, as on a sideways phone.
 * Only the navigation bar: a system bars inset would also count as a status bar, whose padding consumes the side.
 */
internal fun ComposeTestRule.dispatchSideNavigationBar(
    px: Int,
    onLeft: Boolean = false,
) = runOnUiThread {
    val insets =
        WindowInsetsCompat
            .Builder()
            .setInsets(
                WindowInsetsCompat.Type.navigationBars(),
                Insets.of(if (onLeft) px else 0, 0, if (onLeft) 0 else px, 0),
            ).build()
    windowRoots().forEach { ViewCompat.dispatchApplyWindowInsets(it, insets) }
}
