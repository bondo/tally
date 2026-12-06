package dk.bjarkebjarke.tally.domain

import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class ListModelTest :
    FunSpec({
        val list =
            TallyList(
                id = "l1",
                kind = ListKind.PLAIN,
                name = "Pack",
                createdBy = "u1",
                sharedWith = null,
                createdAt = Instant.EPOCH,
                updatedAt = Instant.EPOCH,
                itemCount = 0,
                haveCount = 0,
            )

        // M2.md L4: a list with `deleting` unset is not being deleted; the overview hides one that is.
        test("list: deleting is false when absent and can be set") {
            list.deleting shouldBe false
            list.copy(deleting = true).deleting shouldBe true
        }

        // OQ-18/OQ-19: an anonymised item has null uids; the years are optional and independent.
        test("item: years and uids may be null, and the years are independent") {
            val item =
                ListItem(
                    id = "i1",
                    name = "Milk",
                    have = false,
                    releaseYear = null,
                    reReleaseYear = 2001,
                    createdBy = null,
                    createdAt = Instant.EPOCH,
                    updatedAt = Instant.EPOCH,
                    updatedBy = null,
                )
            item.releaseYear shouldBe null
            item.copy(releaseYear = 1999).reReleaseYear shouldBe 2001
            item.copy(have = true).have shouldBe true
        }
    })
