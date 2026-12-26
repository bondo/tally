package dk.bjarkebjarke.tally.household

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.noOpHouseholdActions
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val NAME = "Anna Margrethe Elisabeth Jensen-Mikkelsen Sørensen"
private const val MIN_BODY_PX = 96f
private const val FAR = 100_000f

/**
 * M2-312 (A-03): at 200 % text on a small phone the explanation of "Make owner" and "Remove" is taller than the
 * dialog, so it scrolls to its last line, with the buttons still on the screen.
 *
 * trace: M2-312 HH-06.2 HH-06.3 LANG-01.2
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HouseholdManageDialogOverflowTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(confirm: ManageConfirm) {
        RuntimeEnvironment.setFontScale(2f)
        val state =
            HouseholdUiState(
                loaded = true,
                myUid = "sam",
                householdId = "h1",
                household = HouseholdState.Live("Vestergade 12", "sam"),
                confirm = confirm,
            )
        compose.setContent { TallyTheme(false) { HouseholdScreen(state, noOpHouseholdActions()) } }
    }

    private fun assertScrollsToTheEnd(
        confirm: ManageConfirm,
        bodyPart: String,
    ) {
        show(confirm)
        val body = compose.onNode(hasScrollAction() and hasText(bodyPart, substring = true))

        fun scroll() = body.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        (scroll().maxValue() > 0f) shouldBe true
        // A long name must not leave the title so tall that there is nothing to scroll in.
        (body.fetchSemanticsNode().boundsInRoot.height >= MIN_BODY_PX) shouldBe true
        body.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, FAR) }
        compose.waitForIdle()
        scroll().value() shouldBe scroll().maxValue()
        compose.onNodeWithTag(CONFIRM_MANAGE_BUTTON_TAG).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "da-w320dp-h568dp-xhdpi")
    fun anOrdinaryNamesDanishTitleIsWholeAt200Percent() {
        show(ManageConfirm.MakeOwner("anna", "Anna Jensen"))
        val layout = mutableListOf<TextLayoutResult>()
        compose
            .onNodeWithText("Gør Anna Jensen til husstandens ejer?")
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        layout.single().run { (0 until lineCount).none { isLineEllipsized(it) } } shouldBe true
    }

    @Test
    @Config(qualifiers = "da-w320dp-h568dp-xhdpi")
    fun theDanishMakeOwnerExplanationScrollsAt200Percent() =
        assertScrollsToTheEnd(ManageConfirm.MakeOwner("anna", NAME), "bliver husstandens ejer")

    @Test
    @Config(qualifiers = "en-w320dp-h568dp-xhdpi")
    fun theEnglishRemoveExplanationScrollsAt200Percent() =
        assertScrollsToTheEnd(ManageConfirm.Remove("anna", NAME), "will lose access")
}
