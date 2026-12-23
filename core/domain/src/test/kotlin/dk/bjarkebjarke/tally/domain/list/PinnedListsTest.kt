package dk.bjarkebjarke.tally.domain.list

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll

// trace: M2-197 LIST-01.9 LIST-01.10 LIST-01.13

/** M2-197: pinned lists come first, and the order the rows came in (either sort) holds inside each group. */
class PinnedListsTest :
    FunSpec({
        test("pinned rows come first and marked; each group keeps its order") {
            checkAll(Arb.list(arbitrary { Arb.boolean().bind() }, 0..8)) { flags ->
                val rows = flags.indices.map { ListRow("l$it", "n", Progress(0, 0), Sharing.Private) }
                val pinned =
                    flags.indices
                        .filter { flags[it] }
                        .map { "l$it" }
                        .toSet()

                val ordered = pinnedFirst(rows, pinned + "gone")

                ordered.map { it.id } shouldBe
                    rows.map { it.id }.filter { it in pinned } + rows.map { it.id }.filter { it !in pinned }
                ordered.map { it.pinned } shouldBe ordered.map { it.id in pinned }
            }
        }
    })
