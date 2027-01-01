package dk.bjarkebjarke.tally.connectivity

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import org.robolectric.Shadows.shadowOf

/** Turns a screen reader on, so that Compose hands Android the reading order; before the content is set. */
fun AndroidComposeTestRule<*, ComponentActivity>.turnOnScreenReader() {
    val manager = activity.getSystemService(AccessibilityManager::class.java)
    shadowOf(manager).setEnabled(true)
    shadowOf(manager).setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
}

/** Each node's id to the id of the node TalkBack reads after it. */
fun AndroidComposeTestRule<*, ComponentActivity>.readingOrder(): Map<Int, Int> {
    val provider = composeView(activity.window.decorView)!!.accessibilityNodeProvider
    val nodes = onAllNodes(SemanticsMatcher("anything") { true }).fetchSemanticsNodes()
    return nodes
        .mapNotNull { node ->
            val info = provider.createAccessibilityNodeInfo(node.id) ?: return@mapNotNull null
            provider.addExtraDataToAccessibilityNodeInfo(node.id, info, BEFORE, null)
            info.extras
                .getInt(BEFORE, NONE)
                .takeIf { it != NONE }
                ?.let { node.id to it }
        }.toMap()
}

private fun composeView(view: View): View? =
    if (view.javaClass.simpleName == "AndroidComposeView") {
        view
    } else {
        (view as? ViewGroup)?.let { group ->
            (0 until group.childCount).firstNotNullOfOrNull { composeView(group.getChildAt(it)) }
        }
    }

private const val NONE = -1
private const val BEFORE = "android.view.accessibility.extra.EXTRA_DATA_TEST_TRAVERSALBEFORE_VAL"
