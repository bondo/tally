package dk.bjarkebjarke.tally.data.shape

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import dk.bjarkebjarke.tally.domain.list.ConflictHalf
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Move
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.NamedStep
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant

// trace: M3-15
// trace: M3-15.3.2
class HistoryPayloadsTest {
    private val now = Sentinel.ServerTimestamp
    private val base = Instant.ofEpochSecond(5)
    private val made = Instant.ofEpochSecond(3)
    private val dune = ItemValues(ItemFields("Dune", 1965, 1984), have = true, createdAt = made)
    private val stored =
        mapOf("name" to "Dune", "have" to true, "createdAt" to made, "releaseYear" to 1965, "reReleaseYear" to 1984)
    private val start = mapOf("item" to "i", "at" to now, "base" to base)

    private fun edit(
        before: ItemFields,
        after: ItemFields,
    ) = HistoryPayloads.entry("i", Edit(before, after), "On screen", base)

    @Test
    fun `the start of a history and a log's document, the only place of the account id`() {
        ListPayloads.historyStarted() shouldBe mapOf("historyFrom" to now, "updatedAt" to now)
        HistoryPayloads.log("u") shouldBe mapOf("uid" to "u", "since" to now)
    }

    @Test
    fun `an add holds the whole item after it, with the server's time while the phone knows no other`() {
        HistoryPayloads.entry("i", Add(dune), "On screen", base) shouldBe
            start + mapOf("before" to null, "after" to stored)
        val new = ItemValues(ItemFields("Milk"), have = false, createdAt = null)
        HistoryPayloads.entry("i", Add(new), "On screen", null) shouldBe
            mapOf(
                "item" to "i",
                "before" to null,
                "after" to mapOf("name" to "Milk", "have" to false, "createdAt" to now),
                "at" to now,
                "base" to null,
            )
    }

    @Test
    fun `a removal holds the whole item before it, and mine only when I had added it`() {
        val removal = start + mapOf("before" to stored, "after" to null)
        HistoryPayloads.entry("i", Remove(dune, mine = false), "On screen", base) shouldBe removal
        HistoryPayloads.entry("i", Remove(dune, mine = true), "On screen", base) shouldBe removal + ("mine" to true)
        HistoryPayloads.entry("i", Remove(dune.copy(createdAt = null), mine = false), "On screen", base) shouldBe
            removal + ("before" to stored + ("createdAt" to now))
    }

    @Test
    fun `an edit holds the changed fields alone, a year that is not there by no key`() {
        edit(ItemFields("Dune", 1965), ItemFields("Dune 2", 1965, 2024)) shouldBe
            start +
            mapOf(
                "before" to mapOf("name" to "Dune"),
                "after" to mapOf("name" to "Dune 2", "reReleaseYear" to 2024),
            )
        edit(ItemFields("Dune", 1965), ItemFields("Dune 2")) shouldBe
            start +
            mapOf("before" to mapOf("name" to "Dune", "releaseYear" to 1965), "after" to mapOf("name" to "Dune 2"))
    }

    // H18: a rename says the item's name itself, and the rules refuse the key there.
    @Test
    fun `an edit that leaves the name alone and a tick say the name on the screen`() {
        edit(ItemFields("Dune", 1965), ItemFields("Dune", 1984)) shouldBe
            start +
            mapOf(
                "before" to mapOf("releaseYear" to 1965),
                "after" to mapOf("releaseYear" to 1984),
                "name" to "On screen",
            )
        edit(ItemFields("Dune", 1965), ItemFields("Dune")) shouldBe
            start +
            mapOf(
                "before" to mapOf("releaseYear" to 1965),
                "after" to emptyMap<String, Any?>(),
                "name" to "On screen",
            )
        for (have in listOf(true, false)) {
            HistoryPayloads.entry("i", SetHave(have), "On screen", base) shouldBe
                start +
                mapOf("before" to mapOf("have" to !have), "after" to mapOf("have" to have), "name" to "On screen")
        }
        runCatching { HistoryPayloads.entry("i", Move(null, "V"), "Dune", base) }.isFailure shouldBe true // M3-25.2
    }

    @Test
    fun `an Undo or Redo names the step before it, and its half or that this one was late`() {
        val plain = HistoryPayloads.entry("i", SetHave(true), "Dune", base)

        fun said(step: NamedStep) = HistoryPayloads.entry("i", SetHave(true), "Dune", base, step) - plain.keys
        val undo = NamedStep(redo = false, before = "e", half = null, late = false)
        said(undo) shouldBe mapOf("undoes" to "e")
        said(undo.copy(redo = true)) shouldBe mapOf("redoes" to "e")
        said(undo.copy(half = ConflictHalf.Other)) shouldBe mapOf("undoes" to "e", "step" to "other")
        said(undo.copy(half = ConflictHalf.Before)) shouldBe mapOf("undoes" to "e", "step" to "before")
        said(undo.copy(redo = true, half = ConflictHalf.Before)) shouldBe mapOf("redoes" to "e", "step" to "before")
        said(undo.copy(half = ConflictHalf.Other, late = true)) shouldBe mapOf("undoes" to "e", "step" to "late")
    }

    @Test
    fun `toFirestore turns the times inside before and after into the SDK's values too`() {
        val sent = HistoryPayloads.entry("i", Add(dune.copy(createdAt = null)), "Dune", base).toFirestore()
        sent["before"] shouldBe null
        sent["base"] shouldBe Timestamp(5, 0)
        sent["after"] shouldBe stored + ("createdAt" to FieldValue.serverTimestamp())
        val removal = HistoryPayloads.entry("i", Remove(dune, mine = true), "Dune", null).toFirestore()
        removal["before"] shouldBe stored + ("createdAt" to Timestamp(3, 0))
        removal["mine"] shouldBe true
        mapOf("placed" to emptyMap<String, Any?>()).toFirestore() shouldBe mapOf("placed" to emptyMap<String, Any?>())
    }
}
