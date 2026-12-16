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
