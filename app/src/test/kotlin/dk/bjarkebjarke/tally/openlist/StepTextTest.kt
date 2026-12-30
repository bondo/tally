package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemValues
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M3-05.1 ITEM-06.1 ITEM-07.1
// trace: M3-28 ITEM-06.3 ITEM-07.1
// trace: M3-25 ITEM-08.15
// trace: M3-25.3 ITEM-08.15

private val heart = ItemValues(ItemFields("Heart"), have = false, createdAt = null)

private fun done(
    change: HistoryChange,
    name: String = "Heart",
) = ItemStep.Done(change, name)

/** The change the step queued: of an Undo, the reverse of what it took back. */
private fun edit(
    from: ItemFields,
    to: ItemFields,
    name: String = from.name,
) = done(HistoryChange.Edit(from, to), name)

/** What [step] says, in English and Danish; null: no message. */
private data class Case(
    val step: ItemStep,
    val redo: Boolean,
    val en: String?,
    val da: String?,
)

private fun undone(
    step: ItemStep,
    en: String,
    da: String,
) = Case(step, false, en, da)

private fun redone(
    step: ItemStep,
    en: String,
    da: String,
) = Case(step, true, en, da)

private val cases =
    listOf(
        undone(done(HistoryChange.Remove(heart, mine = true)), "Undone: “Heart” added", "Fortrudt: »Heart« tilføjet"),
        undone(done(HistoryChange.Add(heart)), "“Heart” is back", "»Heart« er tilbage"),
        undone(done(HistoryChange.SetHave(false)), "Undone: “Heart” ticked", "Fortrudt: flueben sat ved »Heart«"),
        undone(done(HistoryChange.SetHave(true)), "Undone: “Heart” unticked", "Fortrudt: flueben fjernet ved »Heart«"),
        undone(
            edit(ItemFields("Oat milk"), ItemFields("Milk")),
            "Undone: “Milk” renamed to “Oat milk”",
            "Fortrudt: »Milk« omdøbt til »Oat milk«",
        ),
        // the name in an edit of the year alone means nothing: the one the item has is said
        undone(
            edit(ItemFields("Old", 1986), ItemFields("Old", 1985), name = "Heart"),
            "Undone: “Heart” changed",
            "Fortrudt: »Heart« ændret",
        ),
        // a new name with a new year is not only a rename, and the list now shows the name after it
        undone(
            edit(ItemFields("Oat milk", 1986), ItemFields("Milk", 1985)),
            "Undone: “Milk” changed",
            "Fortrudt: »Milk« ændret",
        ),
        redone(done(HistoryChange.Add(heart)), "Redone: “Heart” added", "Gentaget: »Heart« tilføjet"),
        redone(done(HistoryChange.Remove(heart, mine = true)), "Redone: “Heart” removed", "Gentaget: »Heart« fjernet"),
        redone(done(HistoryChange.SetHave(true)), "Redone: “Heart” ticked", "Gentaget: flueben sat ved »Heart«"),
        redone(done(HistoryChange.SetHave(false)), "Redone: “Heart” unticked", "Gentaget: flueben fjernet ved »Heart«"),
        redone(
            edit(ItemFields("Milk"), ItemFields("Oat milk")),
            "Redone: “Milk” renamed to “Oat milk”",
            "Gentaget: »Milk« omdøbt til »Oat milk«",
        ),
        redone(
            edit(ItemFields("Old", 1985), ItemFields("Old", 1986), name = "Heart"),
            "Redone: “Heart” changed",
            "Gentaget: »Heart« ændret",
        ),
        redone(
            edit(ItemFields("Milk", 1985), ItemFields("Oat milk", 1986)),
            "Redone: “Oat milk” changed",
            "Gentaget: »Oat milk« ændret",
        ),
        undone(
            ItemStep.ChangedSince("Dove"),
            "Not undone: someone else changed “Dove”",
            "Ikke fortrudt: en anden har ændret »Dove«",
        ),
        redone(
            ItemStep.ChangedSince("Dove"),
            "Not redone: someone else changed “Dove”",
            "Ikke gentaget: en anden har ændret »Dove«",
        ),
        undone(done(HistoryChange.Move("b", null)), "Undone: “Heart” moved", "Fortrudt: »Heart« flyttet"),
        redone(done(HistoryChange.Move(null, "b")), "Redone: “Heart” moved", "Gentaget: »Heart« flyttet"),
        undone(
            ItemStep.MovedSince("Dove"),
            "Not undone: the order has changed since “Dove” was moved",
            "Ikke fortrudt: rækkefølgen er ændret, siden »Dove« blev flyttet",
        ),
        redone(
            ItemStep.MovedSince("Dove"),
            "Not redone: the order has changed since “Dove” was moved",
            "Ikke gentaget: rækkefølgen er ændret, siden »Dove« blev flyttet",
        ),
        undone(ItemStep.ListFull, "This list is full", "Listen er fuld"),
        undone(
            ItemStep.Skipped(1, done(HistoryChange.SetHave(false))),
            "Undone: “Heart” ticked\n1 change skipped: the same thing was changed later",
            "Fortrudt: flueben sat ved »Heart«\n1 ændring sprunget over: det samme er ændret senere",
        ),
        redone(
            ItemStep.Skipped(30, done(HistoryChange.SetHave(true))),
            "Redone: “Heart” ticked\n30 changes skipped: the same things were changed later",
            "Gentaget: flueben sat ved »Heart«\n30 ændringer sprunget over: det samme er ændret senere",
        ),
        undone(
            ItemStep.Skipped(2, ItemStep.ListFull),
            "This list is full\n2 changes skipped: the same things were changed later",
            "Listen er fuld\n2 ændringer sprunget over: det samme er ændret senere",
        ),
        // nothing taken back: the line stands alone
        undone(
            ItemStep.Skipped(30, ItemStep.Nothing),
            "30 changes skipped: the same things were changed later",
            "30 ændringer sprunget over: det samme er ændret senere",
        ),
        redone(
            ItemStep.Skipped(2, ItemStep.Failed),
            "2 changes skipped: the same things were changed later",
            "2 ændringer sprunget over: det samme er ændret senere",
        ),
        Case(ItemStep.ReadOnly, false, null, null),
        Case(ItemStep.Nothing, false, null, null),
        Case(ItemStep.Failed, false, null, null),
    )

/** M3-05.1: every message of flow.md 5.1 that step 1 can give, each for its own answer, in both languages. */
@RunWith(RobolectricTestRunner::class)
class StepTextTest {
    @get:Rule
    val compose = createComposeRule()

    private fun said(mark: (String) -> String = { it }): List<String?> {
        var said = emptyList<String?>()
        compose.setContent {
            val texts = cases.map { stepText(OpenListNotice.Stepped(it.step, it.redo, 0), mark) }
            SideEffect { said = texts }
        }
        compose.waitForIdle()
        return said
    }

    @Test
    @Config(qualifiers = "en")
    fun english() {
        said() shouldBe cases.map { it.en }
    }

    @Test // M2-388: a name that is not passed through the function is never shortened
    @Config(qualifiers = "en")
    fun everyNameGoesThroughTheFunctionThatShortensIt() {
        said { "<$it>" } shouldBe cases.map { it.en?.replace(Regex("“([^”]*)”"), "“<$1>”") }
    }

    @Test
    @Config(qualifiers = "da")
    fun danish() {
        said() shouldBe cases.map { it.da }
    }
}
