package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemValues
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M3-05.1 ITEM-06.1 ITEM-07.1

private val heart = ItemValues(ItemFields("Heart"), have = false, createdAt = null)

private fun done(
    change: HistoryChange,
    name: String = "Heart",
) = ItemStep.Done(change, name)

/** The change the step queued: of an Undo, the reverse of what it took back. */
private fun edit(
    from: ItemFields,
    to: ItemFields,
) = done(HistoryChange.Edit(from, to), from.name)

/** M3-05.1: every message of flow.md 5.1 that step 1 can give, in both languages. */
@RunWith(RobolectricTestRunner::class)
class StepTextTest {
    @get:Rule
    val compose = createComposeRule()

    private val cases =
        listOf(
            done(HistoryChange.Remove(heart, mine = true)) to false,
            done(HistoryChange.Add(heart)) to false,
            done(HistoryChange.SetHave(false)) to false,
            done(HistoryChange.SetHave(true)) to false,
            edit(ItemFields("Oat milk"), ItemFields("Milk")) to false,
            edit(ItemFields("Heart", 1986), ItemFields("Heart", 1985)) to false,
            done(HistoryChange.Add(heart)) to true,
            done(HistoryChange.Remove(heart, mine = true)) to true,
            done(HistoryChange.SetHave(true)) to true,
            done(HistoryChange.SetHave(false)) to true,
            edit(ItemFields("Milk"), ItemFields("Oat milk")) to true,
            edit(ItemFields("Heart", 1985), ItemFields("Heart", 1986)) to true,
            ItemStep.ChangedSince("Dove") to false,
            ItemStep.ChangedSince("Dove") to true,
            ItemStep.ListFull to false,
        )

    private fun says(texts: List<String>) {
        compose.setContent {
            Column { cases.forEach { (step, redo) -> Text(stepText(OpenListNotice.Stepped(step, redo, 0)).orEmpty()) } }
        }
        texts.distinct().forEach { text -> compose.onNodeWithText(text).assertExists() }
    }

    @Test
    @Config(qualifiers = "en")
    fun english() =
        says(
            listOf(
                "Undone: “Heart” added",
                "“Heart” is back",
                "Undone: “Heart” ticked",
                "Undone: “Heart” unticked",
                "Undone: “Milk” renamed to “Oat milk”",
                "Undone: “Heart” changed",
                "Redone: “Heart” added",
                "Redone: “Heart” removed",
                "Redone: “Heart” ticked",
                "Redone: “Heart” unticked",
                "Redone: “Milk” renamed to “Oat milk”",
                "Redone: “Heart” changed",
                "Not undone: someone else changed “Dove”",
                "Not redone: someone else changed “Dove”",
                "This list is full",
            ),
        )

    @Test
    @Config(qualifiers = "da")
    fun danish() =
        says(
            listOf(
                "Fortrudt: »Heart« tilføjet",
                "»Heart« er tilbage",
                "Fortrudt: flueben sat ved »Heart«",
                "Fortrudt: flueben fjernet ved »Heart«",
                "Fortrudt: »Milk« omdøbt til »Oat milk«",
                "Fortrudt: »Heart« ændret",
                "Gentaget: »Heart« tilføjet",
                "Gentaget: »Heart« fjernet",
                "Gentaget: flueben sat ved »Heart«",
                "Gentaget: flueben fjernet ved »Heart«",
                "Gentaget: »Milk« omdøbt til »Oat milk«",
                "Gentaget: »Heart« ændret",
                "Ikke fortrudt: en anden har ændret »Dove«",
                "Ikke gentaget: en anden har ændret »Dove«",
                "Listen er fuld",
            ),
        )
}
