package dk.bjarkebjarke.tally.household

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.captureGolden
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.noOpHouseholdActions
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * M1-143.1 goldens of the household screen (#551): wireframe 14 (create form, with and without a name error) and 15
 * (members and invites, and an error line), light and dark in en and da, da light and en dark at 200 % (M2-75).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HouseholdScreenScreenshotTest(
    private val name: String,
    private val state: HouseholdUiState,
    private val locale: String,
    private val dark: Boolean,
    private val fontScale: Float,
) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun golden() {
        RuntimeEnvironment.setQualifiers("+$locale-w360dp-h640dp-xhdpi")
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = fontScale)) {
                TallyTheme(dark) { HouseholdScreen(state, noOpHouseholdActions()) }
            }
        }
        val theme = if (dark) "dark" else "light"
        val font = if (fontScale == 2f) "_font200" else ""
        compose.onRoot().captureGolden("Household${name}_${locale}_$theme$font.png")
    }

    companion object {
        private val NONE = HouseholdUiState(loaded = true, myUid = "sam")
        private val LIVE =
            HouseholdUiState(
                loaded = true,
                myUid = "sam",
                householdId = "h1",
                household = HouseholdState.Live("Vestergade 12", "sam"),
                members =
                    listOf(
                        HouseholdMember("sam", "Sam Jensen"),
                        HouseholdMember("anna", "Anna Jensen"),
                        HouseholdMember("mikkel", "Mikkel"),
                    ),
                invites = listOf(InviteRow("K7P2QX", 6), InviteRow("M3R9TD", 1)),
            )
        private val STATES =
            mapOf(
                "Create" to NONE.copy(newName = "Vestergade 12"),
                "CreateNameError" to NONE.copy(newName = " ", nameError = NameError.Empty),
                "Members" to LIVE,
                // Few rows, so the error line below "Delete household" is inside the 360x640 viewport (R1-01).
                "MembersInviteFailed" to
                    LIVE.copy(
                        members = LIVE.members.take(1),
                        invites = emptyList(),
                        message = HouseholdMessage.InviteFailed,
                    ),
            )

        @JvmStatic
        @Parameters(name = "{0} {2} dark={3} font={4}")
        fun parameters(): List<Array<Any>> =
            STATES.flatMap { (name, state) -> VARIANTS.map { (l, d, f) -> arrayOf(name, state, l, d, f) } }

        private val VARIANTS =
            listOf(Triple("en", false, 1f), Triple("en", true, 1f), Triple("da", false, 1f), Triple("da", true, 1f)) +
                Triple("da", false, 2f) + Triple("en", true, 2f)
    }
}
