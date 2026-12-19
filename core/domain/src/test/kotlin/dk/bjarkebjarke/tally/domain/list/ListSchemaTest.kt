package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll

// trace: M2-80

/** M2-80 (owner decision 7578582042): a list whose `schemaVersion` is newer than the app knows is read-only. */
class ListSchemaTest :
    FunSpec({
        val known = ListSchema.KNOWN_VERSION

        test("boundary values: missing, older and equal are editable; newer is read-only") {
            ListSchema.editable(null) shouldBe true // missing, or a non-integer the data layer read as null
            ListSchema.editable(known - 1L) shouldBe true
            ListSchema.editable(known.toLong()) shouldBe true
            ListSchema.editable(known + 1L) shouldBe false
        }

        test("property: editable is exactly stored <= known, for every stored version") {
            checkAll(Arb.choice(Arb.long(), Arb.long(known - 3L..known + 3L))) { stored ->
                // draws near the boundary too
                ListSchema.editable(stored) shouldBe (stored <= known)
            }
        }

        test("property: a newer known version never makes an editable list read-only") {
            checkAll(Arb.long(), Arb.long(0, 1000)) { stored, extra ->
                val knownNow = known + extra.toInt()
                (!ListSchema.editable(stored, known) || ListSchema.editable(stored, knownNow)) shouldBe true
            }
        }

        test("a list carries its read version and says whether it is editable") {
            fun list(version: Long?) =
                TallyList(
                    "a",
                    ListKind.PLAIN,
                    "n",
                    "me",
                    null,
                    java.time.Instant.EPOCH,
                    java.time.Instant.EPOCH,
                    0,
                    0,
                    schemaVersion = version,
                )
            list(null).editable shouldBe true
            list(known.toLong()).editable shouldBe true
            list(known + 1L).editable shouldBe false
        }
    })
