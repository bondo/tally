package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.ListValidation
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import java.time.Instant

private val years = Arb.int(1990..1992).orNull()

private val fields: Arb<ItemFields> =
    Arb.bind(Arb.element("Dune", " Dune ", "Alien", "Alien　"), years, years, ::ItemFields)

private val stored: Arb<ListItem> =
    Arb.bind(Arb.element("Dune", "Alien"), Arb.boolean(), years, years) { name, have, release, reRelease ->
        ListItem("i", name, have, release, reRelease, "u", Instant.EPOCH, Instant.EPOCH, "u")
    }

/** [plan] applied to [item] as the `update()` and the flip write it. */
private fun applied(
    item: ListItem,
    fields: ItemFields,
    plan: ItemSavePlan,
) = item.copy(
    name = if (ItemField.Name in plan.changed) ListValidation.normalizedItemName(fields.name) else item.name,
    have = plan.flip?.have ?: item.have,
    releaseYear = if (ItemField.ReleaseYear in plan.changed) fields.releaseYear else item.releaseYear,
    reReleaseYear = if (ItemField.ReReleaseYear in plan.changed) fields.reReleaseYear else item.reReleaseYear,
)

class ItemSavePlanTest :
    FunSpec({
        // Property (PLAN 3.1 Items, 3.2): a Save writes exactly the fields that differ, so its update() never carries
        // an unchanged one, and a changed have only as the counted flip; applying the plan gives what was saved.
        test("a save plans exactly the differing fields, the flip only when have changes, and gives the saved item") {
            checkAll(stored, fields, Arb.boolean()) { item, wanted, have ->
                val plan = ItemSavePlan.of(item, wanted, have)
                val saved = ListValidation.normalizedItemName(wanted.name)
                applied(item, wanted, plan) shouldBe
                    item.copy(
                        name = saved,
                        have = have,
                        releaseYear = wanted.releaseYear,
                        reReleaseYear = wanted.reReleaseYear,
                    )
                plan.flip shouldBe ItemChange.SetHave("i", have).takeIf { have != item.have }
                (ItemField.Name in plan.changed) shouldBe (saved != item.name)
                (ItemField.ReleaseYear in plan.changed) shouldBe (wanted.releaseYear != item.releaseYear)
                (ItemField.ReReleaseYear in plan.changed) shouldBe (wanted.reReleaseYear != item.reReleaseYear)
            }
        }

        test("an unchanged save plans nothing, a tick alone only the flip, padding is no rename, a cleared year is") {
            val item = ListItem("i", "Dune", false, 1984, null, "u", Instant.EPOCH, Instant.EPOCH, "u")
            val same = ItemFields("Dune", 1984)
            ItemSavePlan.of(item, same, false) shouldBe ItemSavePlan(emptySet(), null)
            ItemSavePlan.of(item, same, true) shouldBe ItemSavePlan(emptySet(), ItemChange.SetHave("i", true))
            ItemSavePlan.of(item, same.copy(name = " Dune "), false) shouldBe ItemSavePlan(emptySet(), null)
            ItemSavePlan.of(item, same.copy(releaseYear = null), false).changed shouldBe setOf(ItemField.ReleaseYear)
        }
    })
