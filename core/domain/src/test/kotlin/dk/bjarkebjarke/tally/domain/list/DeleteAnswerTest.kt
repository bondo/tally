package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.DeleteAnswer.Denied
import dk.bjarkebjarke.tally.domain.list.DeleteAnswer.Found
import dk.bjarkebjarke.tally.domain.list.DeleteAnswer.NoList
import dk.bjarkebjarke.tally.domain.list.DeleteAnswer.None
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

// trace: M3-12.1.3.1 ITEM-06.10

/** M3-12.1.3.1: how a list's delete goes on after a step that failed, and after what the read of the list then says. */
class DeleteAnswerTest :
    FunSpec({
        test("the list is read again after a step that was denied or found no list, not after any other answer") {
            val found = Found(deleting = true, schemaVersion = null)
            for ((answer, again) in listOf(Denied to true, NoList to true, None to false, found to false)) {
                withClue(answer) { answer.readsAgain() shouldBe again }
            }
        }

        test("a list that is gone or no longer readable is deleted, and one whose read has no answer is left") {
            Denied.ended() shouldBe ListDeletion.Deleted
            NoList.ended() shouldBe ListDeletion.Deleted
            None.ended() shouldBe ListDeletion.Left
        }

        test("a list that is still flagged goes on, whichever app wrote it") {
            for (version in VERSIONS) withClue("$version") { Found(deleting = true, version).ended() shouldBe null }
        }

        test("a list without the flag has refused it, and is read only when a newer app wrote it") {
            for (version in VERSIONS) {
                val ended = if (version == NEWER) ListDeletion.ReadOnly else ListDeletion.Failed
                withClue("$version") { Found(deleting = false, version).ended() shouldBe ended }
            }
        }
    }) {
    private companion object {
        const val NEWER = ListSchema.KNOWN_VERSION + 1L
        val VERSIONS = listOf(null, ListSchema.KNOWN_VERSION - 1L, ListSchema.KNOWN_VERSION.toLong(), NEWER)
    }
}
