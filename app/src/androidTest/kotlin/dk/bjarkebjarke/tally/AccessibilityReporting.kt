package dk.bjarkebjarke.tally

import com.google.android.apps.common.testing.accessibility.framework.AccessibilityViewCheckResult
import com.google.android.apps.common.testing.accessibility.framework.integrations.AccessibilityViewCheckException
import com.google.android.apps.common.testing.accessibility.framework.replacements.Rect
import com.google.android.apps.common.testing.accessibility.framework.uielement.ViewHierarchyElement
import dk.bjarkebjarke.tally.testing.AccessibilityFailure
import dk.bjarkebjarke.tally.testing.AccessibilityFailureReport

/**
 * M2-97 (#1008): runs [block]; if an accessibility check fails inside it (an action's check, or
 * tryPerformAccessibilityChecks), the test fails with a message that starts with the check, the node and its
 * window and touch bounds, before any long text.
 */
@Suppress("DEPRECATION") // justified: the ATF check exception has only a deprecated class
fun <T> reportingAccessibilityFailures(block: () -> T): T =
    try {
        block()
    } catch (failure: Throwable) {
        val check =
            generateSequence(
                failure,
            ) { it.cause }.filterIsInstance<AccessibilityViewCheckException>().firstOrNull()
        if (check == null) throw failure
        throw AssertionError(
            check.results.joinToString("\n\n") { AccessibilityFailureReport.format(it.toFailure()) },
            failure,
        )
    }

private fun AccessibilityViewCheckResult.toFailure(): AccessibilityFailure {
    val element: ViewHierarchyElement? = element ?: accessibilityHierarchyCheckResult?.element
    return AccessibilityFailure(
        check = sourceCheckClass.simpleName,
        role = element?.accessibilityClassName?.toString() ?: element?.className?.toString(),
        text = element?.text?.toString() ?: element?.contentDescription?.toString(),
        id = element?.resourceName ?: element?.testTag?.toString(),
        windowBounds = element?.window?.boundsInScreen.asText(),
        touchBounds = element?.boundsInScreen.asText(),
        detail = message.toString(),
    )
}

private fun Rect?.asText() = if (this == null) "unknown" else "[$left,$top][$right,$bottom]"
