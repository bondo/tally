package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.YearsError
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class ItemEditsTest :
    FunSpec({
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
