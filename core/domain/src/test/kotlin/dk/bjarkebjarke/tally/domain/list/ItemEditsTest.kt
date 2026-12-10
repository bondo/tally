package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.YearsError
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll

private val fields: Arb<ItemFields> =
    Arb.bind(
        Arb.element("Dune", " Dune ", "Alien", "Alien　"),
        Arb.boolean(),
        Arb.int(1990..1992).orNull(),
        Arb.int(1990..1992).orNull(),
    ) { name, have, release, reRelease -> ItemFields(name, have, release, reRelease) }

/** [plan] applied to [stored]: the changed fields from [wanted], then the flip. */
private fun applied(
    stored: ItemFields,
    wanted: ItemFields,
    plan: ItemSavePlan,
) = ItemFields(
    name = if (ItemField.Name in plan.changed) wanted.name.trim { it.isWhitespace() } else stored.name,
    have = plan.flip?.have ?: stored.have,
    releaseYear = if (ItemField.ReleaseYear in plan.changed) wanted.releaseYear else stored.releaseYear,
    reReleaseYear = if (ItemField.ReReleaseYear in plan.changed) wanted.reReleaseYear else stored.reReleaseYear,
)

class ItemEditsTest :
    FunSpec({
        // Property (PLAN 3.1 Items, 3.2): a Save writes exactly the fields that differ, so update() never carries an
        // unchanged one, and a changed have only as the counted flip; applying the plan gives what was saved.
        test("a save plans exactly the differing fields and the flip, and applying it gives the saved fields") {
            checkAll(fields.map { it.copy(name = it.name.trim { c -> c.isWhitespace() }) }, fields) { stored, wanted ->
                val plan = ItemEdits.plan("i", stored, wanted)
                applied(stored, wanted, plan) shouldBe wanted.copy(name = wanted.name.trim { it.isWhitespace() })
                (plan.flip != null) shouldBe (stored.have != wanted.have)
                plan.flip?.itemId?.let { it shouldBe "i" }
                (ItemField.Name in plan.changed) shouldBe (stored.name != wanted.name.trim { it.isWhitespace() })
                (ItemField.ReleaseYear in plan.changed) shouldBe (stored.releaseYear != wanted.releaseYear)
                (ItemField.ReReleaseYear in plan.changed) shouldBe (stored.reReleaseYear != wanted.reReleaseYear)
            }
        }

        test("an unchanged save plans nothing; a tick alone plans only the flip; padding is no name change") {
            val stored = ItemFields("Dune", false, 1984, null)
            ItemEdits.plan("i", stored, stored) shouldBe ItemSavePlan(emptySet(), null)
            ItemEdits.plan("i", stored, stored.copy(have = true)) shouldBe
                ItemSavePlan(emptySet(), ItemChange.SetHave("i", true))
            ItemEdits.plan("i", stored, stored.copy(name = " Dune ")) shouldBe ItemSavePlan(emptySet(), null)
            ItemEdits.plan("i", stored, stored.copy(releaseYear = null)).changed shouldBe setOf(ItemField.ReleaseYear)
        }

        test("the input check names the name's error first, then the years', and passes valid fields") {
            val now = 2026

            fun input(
                kind: ListKind,
                fields: ItemFields,
            ) = ItemEdits.input(kind, fields, now)
            input(ListKind.PLAIN, ItemFields(" ", releaseYear = 1)) shouldBe ItemInputError.Name(NameError.Empty)
            input(ListKind.PLAIN, ItemFields("a".repeat(201))) shouldBe ItemInputError.Name(NameError.TooLong)
            input(ListKind.PLAIN, ItemFields("a".repeat(200))) shouldBe null
            input(ListKind.PLAIN, ItemFields("Milk", releaseYear = 2000)) shouldBe
                ItemInputError.Years(YearsError.NotOnPlainList)
            input(ListKind.COLLECTION, ItemFields("Dune", reReleaseYear = 1899)) shouldBe
                ItemInputError.Years(YearsError.ReReleaseOutOfRange)
            input(ListKind.COLLECTION, ItemFields("Dune", releaseYear = now + 51)) shouldBe
                ItemInputError.Years(YearsError.ReleaseOutOfRange)
            input(ListKind.COLLECTION, ItemFields("Dune", releaseYear = now + 50, reReleaseYear = 1900)) shouldBe null
        }
    })
