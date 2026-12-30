package dk.bjarkebjarke.tally.domain.list

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

// trace: M3-12.1.3 ITEM-06.10

/** M3-12.1.3: what the creator and a member take of a deleted list's history. Created at 10, shared at 20. */
class HistoryDeleteTest :
    FunSpec({
        fun by(
            creator: Boolean,
            private: Boolean = true,
        ) = HistoryDelete(creator, created = 10, shared = 20, private)

        test("the creator takes a log from the list's creation on, a member one from the share on, that time too") {
            for ((creator, start) in listOf(true to 10, false to 20)) {
                by(creator).from shouldBe start
                for ((since, goes) in listOf(null to false, start - 1 to false, start to true, start + 1 to true)) {
                    withClue("creator $creator, since $since") { by(creator).takesLog(since) shouldBe goes }
                }
            }
        }

        test("a page is ten entries of the creator and five of a member, and one that is not full is the log's last") {
            for ((creator, page) in listOf(true to 10, false to 5)) {
                by(creator).page shouldBe page
                for (read in 0..page) {
                    withClue("creator $creator, $read") { by(creator).isLast(read) shouldBe (read < page) }
                }
            }
        }

        test("the list goes after its history, but not after a member's part of one the share hid a part of") {
            for (creator in listOf(true, false)) {
                for (private in listOf(true, false)) {
                    withClue("creator $creator, private $private") {
                        by(creator, private).whole shouldBe (creator || !private)
                    }
                }
            }
        }
    })
