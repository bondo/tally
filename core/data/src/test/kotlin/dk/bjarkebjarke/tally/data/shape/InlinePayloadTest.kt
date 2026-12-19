package dk.bjarkebjarke.tally.data.shape

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.File

// trace: M2-76
class InlinePayloadTest {
    private val main = File("src/main/kotlin")

    /**
     * The `set(` and `update(` calls in [source], with a receiver or on an implicit one
     * (`batch().apply { update(...) }`), whose arguments build a map at the call site or use neither a payload builder
     * nor toFirestore(). A `.toFirestore()` on a map built there does not excuse it.
     */
    private fun inline(source: String): List<String> {
        val text =
            source
                .replace(
                    Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL),
                    "",
                ).replace(Regex("//[^\n]*"), "")
        return Regex("""(?<![\w])\.?(set|update)\(""")
            .findAll(text)
            .filterNot { text.substring(0, it.range.first).trimEnd().endsWith("fun") }
            .mapNotNull { match ->
                var depth = 1
                var at = match.range.last + 1
                while (depth > 0 && at < text.length) {
                    when (text[at++]) {
                        '(' -> depth++
                        ')' -> depth--
                    }
                }
                val call = text.substring(match.range.first, at)
                val flag = Regex("""\.?set\((true|false)\)""").matches(call) // an AtomicBoolean
                val built = Regex("""\b(mapOf|mutableMapOf|hashMapOf|buildMap)\(|"\s+to\s""").containsMatchIn(call)
                val fromBuilder = "toFirestore()" in call || "Payloads." in call
                call.takeUnless { flag || (fromBuilder && !built) }
            }.toList()
    }

    @Test
    fun `no write sends a payload built at the call site`() {
        val scanned = main.walkTopDown().filter { it.extension == "kt" && "/shape/" !in it.path }.toList()
        (main.isDirectory && scanned.size >= MIN_FILES) shouldBe true // a wrong working directory scans nothing
        val offenders =
            scanned
                .asSequence()
                .flatMap { file -> inline(file.readText()).map { "${file.name}: ${it.replace(Regex("\\s+"), " ")}" } }
                .toList()
        offenders.joinToString("\n") shouldBe ""
    }

    @Test
    fun `the Firestore sentinels are named in the payload builders only`() {
        main.isDirectory shouldBe true
        val users =
            main
                .walkTopDown()
                .filter { it.extension == "kt" && "/shape/" !in it.path && "FieldValue" in it.readText() }
                .map { it.name }
                .toList()
        users.shouldBeEmpty()
    }

    @Test
    fun `the scan finds an inline payload and passes a built one`() {
        inline("batch.set(ref, mapOf(\"a\" to FieldValue.increment(1)))").size shouldBe 1
        inline("doc.update(ref, mapOf(\"a\" to 1)).commit()").size shouldBe 1
        inline("doc.update(ref, UserPayloads.userName(n).toFirestore())").shouldBeEmpty()
        inline("batch.update(ref, built.toFirestore())").shouldBeEmpty()
    }

    @Test
    fun `the scan finds a write on an implicit receiver and a map built at the site that is then toFirestore()d`() {
        inline("db.batch().apply { update(db.document(\"lists/a\"), mapOf(\"x\" to 1)) }.commit()").size shouldBe 1
        inline("doc.update(mapOf(\"y\" to Sentinel.ServerTimestamp).toFirestore())").size shouldBe 1
        inline("batch().apply { update(item, ItemPayloads.anonymised(a, b).toFirestore()) }").shouldBeEmpty()
        inline("override suspend fun update(x: Int) = 1\nfun set(a: Int) = a").shouldBeEmpty()
    }

    private companion object {
        const val MIN_FILES = 10
    }
}
