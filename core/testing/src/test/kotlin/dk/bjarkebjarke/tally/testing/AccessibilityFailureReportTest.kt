package dk.bjarkebjarke.tally.testing

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test

/** M2-97 (#1008): the check, the node and its bounds come first, so a log cut at 300 characters still shows them. */
class AccessibilityFailureReportTest {
    private fun failure(
        text: String? = "Show only missing",
        detail: String = "Touch target overlaps another",
    ) = AccessibilityFailure(
        check = "TouchTargetSizeCheck",
        role = "Button",
        text = text,
        id = "chip-missing",
        windowBounds = "[0,0][1080,2400]",
        touchBounds = "[40,300][200,360]",
        detail = detail,
    )

    @Test
    fun theFirstLineNamesTheCheckTheNodeAndBothBounds() {
        val first = AccessibilityFailureReport.format(failure()).lines().first()
        for (part in listOf(
            "TouchTargetSizeCheck",
            "Button",
            "Show only missing",
            "chip-missing",
            "[0,0][1080,2400]",
            "[40,300][200,360]",
        )) {
            first shouldContain part
        }
    }

    @Test
    fun theDetailFollowsTheFirstLine() {
        AccessibilityFailureReport
            .format(failure())
            .lines()
            .drop(1)
            .joinToString("\n") shouldContain
            "Touch target overlaps another"
    }

    @Test
    fun aVeryLongTextIsClippedSoTheBoundsStayInTheFirstThreeHundredCharacters() {
        val report = AccessibilityFailureReport.format(failure(text = "x".repeat(5000)))
        report.take(300) shouldContain "[40,300][200,360]"
        (report.lines().first().length < 400) shouldBe true
    }

    @Test
    fun aMultiLineTextStaysOnTheFirstLine() {
        val report = AccessibilityFailureReport.format(failure(text = "a\nb"))
        report.lines().first() shouldContain "a b"
    }

    @Test
    fun aMissingRoleTextOrIdIsShownAsNone() {
        val f = failure(text = null).copy(role = null, id = null)
        AccessibilityFailureReport.format(f).lines().first().let {
            it shouldContain "role none"
            it shouldContain "id none"
            it shouldContain "text none"
        }
    }

    @Test
    fun aLongDetailIsClippedWithAMarkerAndAShortOneIsNot() {
        val long = AccessibilityFailureReport.format(failure(detail = "d".repeat(10_000)))
        long shouldContain "[detail clipped"
        (long.length < 3_000) shouldBe true
        AccessibilityFailureReport.format(failure()) shouldNotContain "clipped"
    }

    @Test
    fun theReportStartsWithTheMarker() {
        AccessibilityFailureReport.format(failure()) shouldStartWith "ACCESSIBILITY CHECK FAILED"
    }
}
