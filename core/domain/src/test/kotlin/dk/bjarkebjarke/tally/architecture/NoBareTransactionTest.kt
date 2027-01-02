package dk.bjarkebjarke.tally.architecture

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.File

// trace: M2-405.1

/**
 * M2-405.1: production code calls Firestore's `runTransaction` in one place only, `Transactions.kt`, which a sign-out
 * can end. Any other call can keep one of the library's five transaction threads for as long as the process lives.
 */
class NoBareTransactionTest {
    private val bare = Regex("""\brunTransaction\b""")

    private fun calls(source: String): List<String> = source.lines().filter(bare::containsMatchIn).map(String::trim)

    @Test
    fun everyFormOfTheCallIsFound() {
        listOf("db.runTransaction { it.get(doc) }", "db.runTransaction<Unit>(ONE) {", "started(db::runTransaction)")
            .forEach { calls(it).size shouldBe 1 }
    }

    @Test
    fun theAppsOwnCallIsNotFound() {
        calls("db.transaction(ONE_ATTEMPT) { it.delete(doc) }").shouldBeEmpty()
    }

    @Test
    fun onlyTransactionsKtCallsIt() {
        val found =
            DataSourceRules
                .productionSourceDirs(File("../.."))
                .flatMap { it.walkTopDown().filter { file -> file.isFile && file.extension == "kt" } }
                .filter { calls(it.readText()).isNotEmpty() }
        found.map { it.name } shouldBe listOf("Transactions.kt")
    }
}
